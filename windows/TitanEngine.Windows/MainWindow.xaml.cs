using System.Diagnostics;
using System.Drawing;
using System.Drawing.Imaging;
using System.IO;
using System.Windows;
using System.Windows.Threading;
using TitanEngine.Core;

namespace TitanEngine.Windows;

public partial class MainWindow : Window
{
    private readonly string _tempDirectory =
        Path.Combine(Path.GetTempPath(), "TitanEngine", Guid.NewGuid().ToString("N"));
    private readonly BinodexBrowserBridge _binodexBridge = new();
    private readonly DispatcherTimer _binodexTimer = new() { Interval = TimeSpan.FromMilliseconds(250) };
    private readonly List<double> _processingSamples = new();
    private Rectangle? _selection;
    private bool _isScanning;
    private bool _autoMode;
    private bool _autoEntryMode;
    private DateTimeOffset? _lastEntryAt;
    private DateTimeOffset? _intervalEnd;
    private string? _selectedPair;
    private int? _selectedExpirySeconds;
    private BinodexTabState? _latestTabState;
    private CancellationTokenSource? _autoCancellation;
    private CancellationTokenSource? _scanCancellation;
    private double _savedLeft;
    private double _savedTop;

    public MainWindow()
    {
        InitializeComponent();
        _binodexBridge.ObservedData += BinodexBridge_ObservedData;
        _binodexBridge.TabStateChanged += BinodexBridge_TabStateChanged;
        _binodexBridge.StatusChanged += BinodexBridge_StatusChanged;
        _binodexTimer.Tick += BinodexTimer_Tick;
        _binodexTimer.Start();
        _ = StartBinodexBridgeAsync();
    }

    private async Task StartBinodexBridgeAsync()
    {
        await _binodexBridge.StartAsync();
    }

    private void BinodexBridge_StatusChanged(object? sender, string status)
    {
        Dispatcher.Invoke(() =>
        {
            BinodexStatus.Text = status.Contains("CONNECTED", StringComparison.OrdinalIgnoreCase)
                ? "CONNECTED"
                : status;
            BinodexStatus.Foreground = status.Contains("CONNECTED", StringComparison.OrdinalIgnoreCase)
                ? System.Windows.Media.Brushes.LimeGreen
                : System.Windows.Media.Brushes.Orange;
        });
    }

    private void BinodexBridge_TabStateChanged(object? sender, BinodexTabState state)
    {
        Dispatcher.Invoke(() =>
        {
            _latestTabState = state;
            if (!string.IsNullOrWhiteSpace(state.Pair))
                _selectedPair = state.Pair;
            _selectedExpirySeconds = state.ExpirySeconds ?? _selectedExpirySeconds;
            BinodexStatus.Text = "CONNECTED";
            BinodexStatus.Foreground = System.Windows.Media.Brushes.LimeGreen;
            UpdateBinodexDisplay();
        });
    }

    private void BinodexBridge_ObservedData(object? sender, BinodexObservedData observed)
    {
        var snapshot = BinodexDataParser.Parse(observed);
        if (snapshot is null)
            return;
        Dispatcher.Invoke(() =>
        {
            if (!string.IsNullOrWhiteSpace(snapshot.Pair) && snapshot.Pair != "—")
                _selectedPair = snapshot.Pair;
            if (snapshot.Price is not null)
                BinodexPairPrice.Text =
                    $"Пара: {_selectedPair ?? snapshot.Pair}  Цена: {snapshot.Price.Value:F5}";
            if (snapshot.ExpirySeconds is not null)
                _selectedExpirySeconds = snapshot.ExpirySeconds;
            if (snapshot.IntervalEnd is not null)
                _intervalEnd = snapshot.IntervalEnd;
            UpdateBinodexDisplay();
        });
    }

    private void BinodexTimer_Tick(object? sender, EventArgs e)
    {
        if (_intervalEnd is null)
            return;
        var remaining = _intervalEnd.Value - DateTimeOffset.UtcNow;
        if (remaining < TimeSpan.Zero)
            remaining = TimeSpan.Zero;
        BinodexExpiryTimer.Text =
            $"Экспирация: {_selectedExpirySeconds?.ToString() ?? "—"} сек  Таймер: {remaining:mm\\:ss}";
    }

    private void UpdateBinodexDisplay()
    {
        BinodexPairPrice.Text =
            $"Пара: {_selectedPair ?? "—"}  Цена: {_latestTabState?.Price?.ToString("F5") ?? "—"}";
        BinodexExpiryTimer.Text =
            $"Экспирация: {_selectedExpirySeconds?.ToString() ?? "—"} сек  Таймер: —";
    }

    private void SelectButton_Click(object sender, RoutedEventArgs e)
    {
        if (_isScanning) return;
        var selector = new SelectionWindow();
        Hide();
        try
        {
            if (selector.ShowDialog() == true)
            {
                _selection = selector.SelectedRegion;
                SelectionStatus.Text = $"Область: {_selection.Value.Width} × {_selection.Value.Height}";
            }
        }
        finally
        {
            Show();
            Activate();
            Topmost = true;
        }
    }

    private async void ScanButton_Click(object sender, RoutedEventArgs e)
    {
        if (_isScanning) return;
        if (_selection is null)
        {
            MessageBox.Show("Сначала выделите область графика.", "TITAN ENGINE",
                MessageBoxButton.OK, MessageBoxImage.Information);
            return;
        }

        _isScanning = true;
        _scanCancellation = new CancellationTokenSource();
        var cancellationToken = _scanCancellation.Token;
        ScanButton.IsEnabled = false;
        SelectButton.IsEnabled = false;
        StopButton.IsEnabled = true;
        ScanProgress.Value = 0;
        ScanStatus.Text = "Сканирование...";
        StatusIndicator.Text = "СКАНИРУЮ";
        StatusIndicator.Foreground = System.Windows.Media.Brushes.DeepSkyBlue;
        Directory.CreateDirectory(_tempDirectory);

        foreach (var file in Directory.EnumerateFiles(_tempDirectory))
            File.Delete(file);

        var duration = DurationCombo.SelectedIndex switch
        {
            0 => 5,
            2 => 15,
            3 => 20,
            _ => 10
        };
        var frameCount = FramesCombo.SelectedIndex switch
        {
            0 => 5,
            2 => 20,
            _ => 10
        };
        var useAdb = SourceCombo.SelectedIndex == 1;
        var framePaths = new List<string>();
        try
        {
            var interval = TimeSpan.FromMilliseconds((double)duration * 1000 / frameCount);
            for (var i = 0; i < frameCount; i++)
            {
                cancellationToken.ThrowIfCancellationRequested();
                Bitmap frame;
                if (useAdb)
                {
                    using var fullScreen = await CaptureAndroidFrameAsync(cancellationToken);
                    frame = CaptureSelectedAndroidFrame(fullScreen);
                }
                else
                    frame = CaptureDesktopFrame();

                var path = Path.Combine(_tempDirectory, $"frame-{i:D2}.png");
                frame.Save(path, ImageFormat.Png);
                frame.Dispose();
                framePaths.Add(path);
                ScanProgress.Value = (i + 1) * 100d / frameCount;
                ScanStatus.Text = $"Кадр {i + 1} из {frameCount}";
                if (i + 1 < frameCount)
                    await Task.Delay(interval, cancellationToken);
            }

            cancellationToken.ThrowIfCancellationRequested();
            ScanStatus.Text = "Анализ последовательности...";
            StatusIndicator.Text = "АНАЛИЗИРУЮ";
            var result = await new TitanEngine.Core.TitanEngine().AnalyzeFilesAsync(framePaths);
            cancellationToken.ThrowIfCancellationRequested();
            DirectionText.Text = result.Direction;
            DirectionText.Foreground = result.Direction == "BUY"
                ? System.Windows.Media.Brushes.LimeGreen
                : System.Windows.Media.Brushes.IndianRed;
            BuyText.Text = $"BUY {result.BuyPercent:F0}%";
            SellText.Text = $"SELL {result.SellPercent:F0}%";
            ExplanationText.Text = result.Explanation;
            TrendText.Text = result.Trend;
            ScanStatus.Text = "Сканирование завершено";
            StatusIndicator.Text = "ГОТОВ";
            StatusIndicator.Foreground = System.Windows.Media.Brushes.Gray;
        }
        catch (OperationCanceledException)
        {
            ScanStatus.Text = "Сканирование остановлено";
            StatusIndicator.Text = "ОСТАНОВЛЕН";
            StatusIndicator.Foreground = System.Windows.Media.Brushes.Orange;
        }
        catch (Exception ex)
        {
            ScanStatus.Text = "Ошибка анализа";
            ExplanationText.Text = ex.Message;
            StatusIndicator.Text = "ОШИБКА";
            StatusIndicator.Foreground = System.Windows.Media.Brushes.IndianRed;
        }
        finally
        {
            _isScanning = false;
            _scanCancellation?.Dispose();
            _scanCancellation = null;
            ScanButton.IsEnabled = true;
            SelectButton.IsEnabled = true;
            StopButton.IsEnabled = false;
        }
    }

    private void StopButton_Click(object sender, RoutedEventArgs e)
    {
        if (!_isScanning) return;
        StopButton.IsEnabled = false;
        ScanStatus.Text = "Остановка...";
        _scanCancellation?.Cancel();
    }

    private void AutoButton_Click(object sender, RoutedEventArgs e)
    {
        if (_autoMode)
        {
            StopAutomation();
            return;
        }
        if (_selection is null)
        {
            MessageBox.Show("Сначала выделите область графика.", "TITAN ENGINE",
                MessageBoxButton.OK, MessageBoxImage.Information);
            return;
        }
        if (_selectedPair is null || _selectedExpirySeconds is null)
        {
            MessageBox.Show("Дождитесь синхронизации пары и экспирации с BINODEX.",
                "TITAN ENGINE", MessageBoxButton.OK, MessageBoxImage.Information);
            return;
        }

        _autoMode = true;
        _autoCancellation = new CancellationTokenSource();
        AutoButton.Content = "АВТО: ВКЛ";
        AutoButton.Background = System.Windows.Media.Brushes.DarkGreen;
        AutoEntryButton.IsEnabled = true;
        StopAutomationButton.IsEnabled = true;
        ScanStatus.Text = "Автоматический цикл запущен";
        _ = RunAutomationLoopAsync(_autoCancellation.Token);
    }

    private void AutoEntryButton_Click(object sender, RoutedEventArgs e)
    {
        _autoEntryMode = !_autoEntryMode;
        AutoEntryButton.Content = _autoEntryMode ? "АВТОВХОД: ВКЛ" : "АВТОВХОД";
        AutoEntryButton.Background = _autoEntryMode
            ? System.Windows.Media.Brushes.DarkOrange
            : System.Windows.Media.Brushes.DarkSlateGray;
    }

    private void StopAutomationButton_Click(object sender, RoutedEventArgs e)
    {
        StopAutomation();
    }

    private void StopAutomation()
    {
        _autoCancellation?.Cancel();
        _autoMode = false;
        _autoEntryMode = false;
        AutoButton.Content = "АВТО";
        AutoButton.Background = new System.Windows.Media.SolidColorBrush(
            (System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString("#176B45"));
        AutoEntryButton.Content = "АВТОВХОД";
        AutoEntryButton.IsEnabled = false;
        AutoEntryButton.Background = new System.Windows.Media.SolidColorBrush(
            (System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString("#7A4E17"));
        StopAutomationButton.IsEnabled = false;
        ScanStatus.Text = "Автоматизация остановлена";
    }

    private async Task RunAutomationLoopAsync(CancellationToken cancellationToken)
    {
        try
        {
            while (!cancellationToken.IsCancellationRequested)
            {
                if (_intervalEnd is null)
                {
                    await Task.Delay(500, cancellationToken);
                    continue;
                }

                var intervalEnd = _intervalEnd.Value;
                var averageProcessing = _processingSamples.Count > 0
                    ? TimeSpan.FromMilliseconds(_processingSamples.Average())
                    : TimeSpan.FromSeconds(3);
                var lead = averageProcessing + TimeSpan.FromSeconds(1);
                var scanStart = intervalEnd - lead;
                var wait = scanStart - DateTimeOffset.UtcNow;
                if (wait > TimeSpan.Zero)
                {
                    await Task.Delay(wait, cancellationToken);
                }
                else if (wait < -lead)
                {
                    await Task.Delay(500, cancellationToken);
                    continue;
                }

                var signalPair = _selectedPair;
                var signalExpiry = _selectedExpirySeconds;
                var signalResult = await CaptureAndAnalyzeOnceAsync(cancellationToken);
                if (signalResult is null)
                    continue;

                var remaining = intervalEnd - DateTimeOffset.UtcNow;
                if (remaining < TimeSpan.FromMilliseconds(500) ||
                    remaining > TimeSpan.FromSeconds(2))
                {
                    ScanStatus.Text = "Сигнал пропущен: контрольный момент истёк";
                    continue;
                }
                if (!PairsMatch(signalPair, _selectedPair) ||
                    signalExpiry != _selectedExpirySeconds)
                {
                    ScanStatus.Text = "Сигнал пропущен: пара или экспирация изменились";
                    continue;
                }

                ApplyAnalysisResult(signalResult);
                ScanStatus.Text = $"Сигнал актуален: {signalResult.Direction} "
                    + $"{GetConfidence(signalResult):F0}%";
                if (_autoEntryMode)
                    await QueueConfirmedEntryAsync(signalResult.Direction,
                        signalPair, signalExpiry, intervalEnd, cancellationToken);
                await Task.Delay(TimeSpan.FromMilliseconds(
                    Math.Max(100, (intervalEnd - DateTimeOffset.UtcNow).TotalMilliseconds)),
                    cancellationToken);
            }
        }
        catch (OperationCanceledException)
        {
            // Stopping automation is intentional.
        }
        catch (Exception ex)
        {
            Dispatcher.Invoke(() =>
            {
                ScanStatus.Text = "Ошибка автоматизации";
                ExplanationText.Text = ex.Message;
            });
        }
    }

    private async Task<TitanAnalysis?> CaptureAndAnalyzeOnceAsync(CancellationToken cancellationToken)
    {
        if (_selection is null)
            return null;
        var startedAt = DateTimeOffset.UtcNow;
        Directory.CreateDirectory(_tempDirectory);
        foreach (var file in Directory.EnumerateFiles(_tempDirectory))
            File.Delete(file);

        var framePaths = new List<string>();
        const int frameCount = 10;
        var frameInterval = TimeSpan.FromMilliseconds(200);
        for (var i = 0; i < frameCount; i++)
        {
            cancellationToken.ThrowIfCancellationRequested();
            using var frame = CaptureDesktopFrame();
            var path = Path.Combine(_tempDirectory, $"auto-{i:D2}.png");
            frame.Save(path, ImageFormat.Png);
            framePaths.Add(path);
            Dispatcher.Invoke(() =>
            {
                ScanProgress.Value = (i + 1) * 100d / frameCount;
                ScanStatus.Text = $"Автокадр {i + 1} из {frameCount}";
            });
            if (i + 1 < frameCount)
                await Task.Delay(frameInterval, cancellationToken);
        }

        cancellationToken.ThrowIfCancellationRequested();
        Dispatcher.Invoke(() => ScanStatus.Text = "Анализ автоматического кадра...");
        var result = await new TitanEngine.Core.TitanEngine().AnalyzeFilesAsync(framePaths);
        var elapsed = (DateTimeOffset.UtcNow - startedAt).TotalMilliseconds;
        _processingSamples.Add(elapsed);
        if (_processingSamples.Count > 20)
            _processingSamples.RemoveAt(0);
        return result;
    }

    private async Task QueueConfirmedEntryAsync(string direction, string? pair, int? expiry,
        DateTimeOffset intervalEnd, CancellationToken cancellationToken)
    {
        if (_lastEntryAt is not null &&
            intervalEnd - _lastEntryAt.Value < TimeSpan.FromSeconds(30))
            return;
        if (_latestTabState is null || !PairsMatch(pair, _latestTabState.Pair))
            return;
        if (expiry != _latestTabState.ExpirySeconds)
            return;
        var endWait = intervalEnd - DateTimeOffset.UtcNow;
        if (endWait > TimeSpan.Zero)
            await Task.Delay(endWait, cancellationToken);
        if (DateTimeOffset.UtcNow - intervalEnd > TimeSpan.FromMilliseconds(750))
            return;
        _binodexBridge.QueueAction(direction);
        _lastEntryAt = DateTimeOffset.UtcNow;
        Dispatcher.Invoke(() =>
            ScanStatus.Text = $"Подтвержденное действие отправлено: {direction}");
    }

    private void ApplyAnalysisResult(TitanAnalysis result)
    {
        DirectionText.Text = result.Direction;
        DirectionText.Foreground = result.Direction == "BUY"
            ? System.Windows.Media.Brushes.LimeGreen
            : System.Windows.Media.Brushes.IndianRed;
        BuyText.Text = $"BUY {result.BuyPercent:F0}%";
        SellText.Text = $"SELL {result.SellPercent:F0}%";
        ExplanationText.Text = result.Explanation;
        TrendText.Text = result.Trend;
    }

    private static double GetConfidence(TitanAnalysis result)
    {
        return Math.Max(result.BuyPercent, result.SellPercent);
    }

    private static bool PairsMatch(string? first, string? second)
    {
        if (string.IsNullOrWhiteSpace(first) || string.IsNullOrWhiteSpace(second))
            return false;
        static string Normalize(string value) =>
            new(value.Where(char.IsLetterOrDigit).Select(char.ToUpperInvariant).ToArray());
        return Normalize(first) == Normalize(second);
    }

    private void TitleBar_MouseLeftButtonDown(object sender, System.Windows.Input.MouseButtonEventArgs e)
    {
        if (e.LeftButton == System.Windows.Input.MouseButtonState.Pressed)
            DragMove();
    }

    private void MinimizeButton_Click(object sender, RoutedEventArgs e)
    {
        _savedLeft = Left;
        _savedTop = Top;
        WindowState = WindowState.Minimized;
    }

    private void RestoreButton_Click(object sender, RoutedEventArgs e)
    {
        if (WindowState == WindowState.Maximized)
        {
            WindowState = WindowState.Normal;
            Width = 340;
            Height = 390;
            Left = _savedLeft;
            Top = _savedTop;
        }
        else
        {
            _savedLeft = Left;
            _savedTop = Top;
            WindowState = WindowState.Maximized;
        }
    }

    private void CloseButton_Click(object sender, RoutedEventArgs e)
    {
        _scanCancellation?.Cancel();
        _autoCancellation?.Cancel();
        Close();
    }

    protected override async void OnClosed(EventArgs e)
    {
        _binodexTimer.Stop();
        _scanCancellation?.Cancel();
        _autoCancellation?.Cancel();
        await _binodexBridge.DisposeAsync();
        base.OnClosed(e);
    }

    private Bitmap CaptureDesktopFrame()
    {
        var region = _selection!.Value;
        var bitmap = new Bitmap(region.Width, region.Height, PixelFormat.Format32bppArgb);
        using var graphics = Graphics.FromImage(bitmap);
        graphics.CopyFromScreen(region.Left, region.Top, 0, 0, region.Size,
            CopyPixelOperation.SourceCopy);
        return bitmap;
    }

    private static async Task<Bitmap> CaptureAndroidFrameAsync(CancellationToken cancellationToken)
    {
        var output = Path.Combine(Path.GetTempPath(), $"titan-adb-{Guid.NewGuid():N}.png");
        var process = Process.Start(new ProcessStartInfo
        {
            FileName = "adb",
            Arguments = "exec-out screencap -p",
            RedirectStandardOutput = true,
            UseShellExecute = false,
            CreateNoWindow = true
        }) ?? throw new InvalidOperationException("Не удалось запустить ADB");

        try
        {
            await using var file = File.Create(output);
            await process.StandardOutput.BaseStream.CopyToAsync(file, cancellationToken);
            await process.WaitForExitAsync(cancellationToken);
            if (process.ExitCode != 0)
                throw new InvalidOperationException("ADB не получил изображение экрана смартфона");
            var bitmap = new Bitmap(output);
            File.Delete(output);
            return bitmap;
        }
        catch
        {
            if (!process.HasExited)
            {
                process.Kill(entireProcessTree: true);
                await process.WaitForExitAsync();
            }
            File.Delete(output);
            throw;
        }
    }

    private Bitmap CaptureSelectedAndroidFrame(Bitmap fullScreen)
    {
        var region = _selection!.Value;
        var virtualLeft = (int)SystemParameters.VirtualScreenLeft;
        var virtualTop = (int)SystemParameters.VirtualScreenTop;
        var virtualWidth = (int)SystemParameters.VirtualScreenWidth;
        var virtualHeight = (int)SystemParameters.VirtualScreenHeight;
        var x = (int)((region.Left - virtualLeft) * (fullScreen.Width - 1d) / virtualWidth);
        var y = (int)((region.Top - virtualTop) * (fullScreen.Height - 1d) / virtualHeight);
        var width = Math.Max(1, (int)(region.Width * fullScreen.Width / (double)virtualWidth));
        var height = Math.Max(1, (int)(region.Height * fullScreen.Height / (double)virtualHeight));
        x = Math.Clamp(x, 0, fullScreen.Width - 1);
        y = Math.Clamp(y, 0, fullScreen.Height - 1);
        width = Math.Min(width, fullScreen.Width - x);
        height = Math.Min(height, fullScreen.Height - y);
        var cropped = new Bitmap(width, height, PixelFormat.Format24bppRgb);
        using var graphics = Graphics.FromImage(cropped);
        graphics.DrawImage(fullScreen, new Rectangle(0, 0, width, height),
            new Rectangle(x, y, width, height), GraphicsUnit.Pixel);
        fullScreen.Dispose();
        return cropped;
    }
}
