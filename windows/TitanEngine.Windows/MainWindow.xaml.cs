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
    private readonly BinodexCandleAnalyzer _candleAnalyzer = new();
    private readonly BinodexSignalHistory _signalHistory = new();
    private Rectangle? _selection;
    private bool _isScanning;
    private bool _autoMode;
    private bool _autoEntryMode;
    private DateTimeOffset? _lastEntryAt;
    private DateTimeOffset? _intervalEnd;
    private DateTimeOffset? _lastSignalAt;
    private string? _lastSignalIntervalKey;
    private string? _selectedPair;
    private int? _selectedExpirySeconds;
    private int? _selectedTimeframeSeconds;
    private double? _currentPrice;
    private BinodexCandleSignal? _latestSignal;
    private DateTimeOffset? _lastCandleOpenTime;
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
        _binodexBridge.TradeConfirmation += BinodexBridge_TradeConfirmation;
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

    private void BinodexBridge_TradeConfirmation(object? sender,
        BinodexTradeConfirmation confirmation)
    {
        Dispatcher.Invoke(() =>
            ScanStatus.Text = confirmation.Ok
                ? $"Кнопка BINODEX подтверждена: {confirmation.Direction}; итог сделки не подтверждён"
                : $"Вход отклонён: {confirmation.Reason ?? "не подтверждён"}");
    }

    private void BinodexBridge_TabStateChanged(object? sender, BinodexTabState state)
    {
        Dispatcher.Invoke(() =>
        {
            _latestTabState = state;
            if (!string.IsNullOrWhiteSpace(state.Pair))
                _selectedPair = state.Pair;
            _selectedExpirySeconds = state.ExpirySeconds ?? _selectedExpirySeconds;
            _selectedTimeframeSeconds = state.TimeframeSeconds ?? _selectedTimeframeSeconds;
            BinodexStatus.Text = "CONNECTED";
            BinodexStatus.Foreground = System.Windows.Media.Brushes.LimeGreen;
            UpdateBinodexDisplay();
        });
    }

    private void BinodexBridge_ObservedData(object? sender, BinodexObservedData observed)
    {
        var marketFrame = BinodexDataParser.ParseMarketFrame(observed);
        if (marketFrame is not null)
            Dispatcher.Invoke(() => ProcessMarketFrame(marketFrame));
        var snapshot = BinodexDataParser.Parse(observed);
        if (snapshot is null)
            return;
        Dispatcher.Invoke(() =>
        {
            if (!string.IsNullOrWhiteSpace(snapshot.Pair) && snapshot.Pair != "—")
                _selectedPair = snapshot.Pair;
            if (snapshot.Price is not null)
                _currentPrice = snapshot.Price;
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

    private void ProcessMarketFrame(BinodexMarketFrame frame)
    {
        if (frame.Pair is not null)
            _selectedPair = frame.Pair;
        if (frame.Price is not null)
            _currentPrice = frame.Price;
        if (frame.TimeframeSeconds is not null)
            _selectedTimeframeSeconds = frame.TimeframeSeconds;

        var time = frame.Time ?? DateTimeOffset.UtcNow;
        var timeframe = frame.TimeframeSeconds ?? _selectedTimeframeSeconds ?? 60;
        var openSeconds = time.ToUnixTimeSeconds() -
            Math.Abs(time.ToUnixTimeSeconds()) % timeframe;
        _intervalEnd = DateTimeOffset.FromUnixTimeSeconds(openSeconds)
            .AddSeconds(timeframe);
        if (frame.Price is not null)
            _candleAnalyzer.AddTick(time, frame.Price.Value);
        if (frame.Open is not null && frame.High is not null &&
            frame.Low is not null && frame.Close is not null)
        {
            var openTime = DateTimeOffset.FromUnixTimeSeconds(openSeconds);
            _candleAnalyzer.AddCandle(new BinodexCandle(
                openTime,
                openTime.AddSeconds(timeframe),
                frame.Open.Value,
                frame.High.Value,
                frame.Low.Value,
                frame.Close.Value,
                frame.Volume ?? 0,
                frame.Time is not null && frame.Time.Value >= openTime.AddSeconds(timeframe)));
            if (_lastCandleOpenTime is not null &&
                openTime > _lastCandleOpenTime &&
                _latestSignal?.CurrentCandle is not null)
            {
                var actualDirection = frame.Close > frame.Open
                    ? "BUY"
                    : frame.Close < frame.Open ? "SELL" : "NEUTRAL";
                _signalHistory.UpdateForecast(
                    openTime, frame.Open.Value, actualDirection);
                UpdateSignalAccuracy();
            }
            _lastCandleOpenTime = openTime;
        }
        UpdateBinodexDisplay();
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
        if (_selectedTimeframeSeconds is not null)
            BinodexExpiryTimer.Text =
                $"ТФ: {_selectedTimeframeSeconds} сек  До закрытия: {remaining:mm\\:ss}";
    }

    private void UpdateBinodexDisplay()
    {
        BinodexPairPrice.Text =
            $"Пара: {_selectedPair ?? "—"}  Цена: {_latestTabState?.Price?.ToString("F5") ?? "—"}";
        BinodexExpiryTimer.Text =
            $"ТФ: {_selectedTimeframeSeconds?.ToString() ?? "—"} сек  Эксп: {_selectedExpirySeconds?.ToString() ?? "—"} сек";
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
        if (_selectedPair is null || _selectedTimeframeSeconds is null)
        {
            MessageBox.Show("Дождитесь синхронизации пары и таймфрейма с BINODEX.",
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
        AutoEntryButton.Content = _autoEntryMode ? "АВТОСДЕЛКА: ВКЛ" : "АВТОСДЕЛКА";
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
        AutoEntryButton.Content = "АВТОСДЕЛКА";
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
                var timeframe = _selectedTimeframeSeconds;
                if (timeframe is null || timeframe.Value <= 0)
                {
                    await Task.Delay(500, cancellationToken);
                    continue;
                }

                var now = DateTimeOffset.UtcNow;
                var epoch = now.ToUnixTimeSeconds();
                var intervalStartSeconds = epoch - Math.Abs(epoch) % timeframe.Value;
                var intervalStart = DateTimeOffset.FromUnixTimeSeconds(intervalStartSeconds);
                var intervalEnd = intervalStart.AddSeconds(timeframe.Value);
                _intervalEnd = intervalEnd;
                var signalTime = intervalEnd.AddSeconds(-5);
                var wait = signalTime - DateTimeOffset.UtcNow;
                if (wait > TimeSpan.Zero)
                    await Task.Delay(wait, cancellationToken);
                else if (wait < TimeSpan.FromSeconds(-2))
                    continue;

                var signalPair = _selectedPair;
                var signalExpiry = _selectedExpirySeconds;
                if (_latestTabState?.TimeframeSeconds is not null &&
                    _latestTabState.TimeframeSeconds != timeframe)
                {
                    Dispatcher.Invoke(() =>
                        ScanStatus.Text = "АВТО пропущен: таймфрейм BINODEX расходится");
                    await Task.Delay(1000, cancellationToken);
                    continue;
                }
                var intervalKey = intervalStart.ToUnixTimeSeconds().ToString();
                if (_lastSignalIntervalKey == intervalKey)
                    continue;
                BinodexCandleSignal signalResult;
                try
                {
                    signalResult = _candleAnalyzer.Analyze(timeframe.Value);
                }
                catch (Exception ex)
                {
                    Dispatcher.Invoke(() => ScanStatus.Text = ex.Message);
                    await Task.Delay(500, cancellationToken);
                    continue;
                }

                _lastSignalIntervalKey = intervalKey;
                _lastSignalAt = DateTimeOffset.UtcNow;
                _latestSignal = signalResult;
                ApplyCandleAnalysis(signalResult);
                if (signalPair is not null && timeframe is not null)
                {
                    _signalHistory.Record(new BinodexSignalHistoryEntry(
                        signalPair,
                        timeframe.Value,
                        DateTimeOffset.UtcNow,
                        signalResult.Direction,
                        GetConfidence(signalResult),
                        signalResult.Price ?? _currentPrice ?? 0,
                        null,
                        null,
                        null));
                    UpdateSignalAccuracy();
                }
                ScanStatus.Text = $"Сигнал за T-5: {signalResult.Direction} "
                    + $"{GetConfidence(signalResult):F0}%";
                if (_autoEntryMode)
                    await QueueConfirmedEntryAsync(signalResult.Direction,
                        signalPair, signalExpiry, intervalEnd, cancellationToken);
                await Task.Delay(TimeSpan.FromSeconds(1), cancellationToken);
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
        if (_latestTabState.TimeframeSeconds is not null &&
            _selectedTimeframeSeconds is not null &&
            _latestTabState.TimeframeSeconds != _selectedTimeframeSeconds)
            return;
        var entryTime = intervalEnd.AddSeconds(-1);
        var endWait = entryTime - DateTimeOffset.UtcNow;
        if (endWait > TimeSpan.Zero)
            await Task.Delay(endWait, cancellationToken);
        if (DateTimeOffset.UtcNow - intervalEnd > TimeSpan.Zero ||
            intervalEnd - DateTimeOffset.UtcNow > TimeSpan.FromSeconds(1.5))
            return;
        _binodexBridge.QueueAction(direction);
        _lastEntryAt = DateTimeOffset.UtcNow;
        Dispatcher.Invoke(() =>
            ScanStatus.Text = $"Подтвержденное действие отправлено: {direction}");
    }

    private void ApplyCandleAnalysis(BinodexCandleSignal result)
    {
        DirectionText.Text = result.Direction;
        DirectionText.Foreground = result.Direction == "BUY"
            ? System.Windows.Media.Brushes.LimeGreen
            : System.Windows.Media.Brushes.IndianRed;
        BuyText.Text = $"BUY {result.BuyPercent:F0}%";
        SellText.Text = $"SELL {result.SellPercent:F0}%";
        ExplanationText.Text = $"{result.Trend}. {result.Warning}";
        TrendText.Text = result.Trend;
        MarketStructureText.Text =
            $"Структура: {result.MarketStructure}; Импульс: {result.Impulse}";
    }

    private static double GetConfidence(BinodexCandleSignal result)
    {
        return Math.Max(result.BuyPercent, result.SellPercent);
    }

    private void UpdateSignalAccuracy()
    {
        var accuracy = _signalHistory.GetAccuracy();
        SignalAccuracyText.Text = accuracy.Total == 0
            ? "Проверено прогнозов: —"
            : $"Проверено: {accuracy.Total}  Точность: {accuracy.Accuracy:F1}%";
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
