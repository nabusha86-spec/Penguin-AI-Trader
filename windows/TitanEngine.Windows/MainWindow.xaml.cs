using System.Diagnostics;
using System.Drawing;
using System.Drawing.Imaging;
using System.IO;
using System.Windows;
using TitanEngine.Core;

namespace TitanEngine.Windows;

public partial class MainWindow : Window
{
    private readonly string _tempDirectory =
        Path.Combine(Path.GetTempPath(), "TitanEngine", Guid.NewGuid().ToString("N"));
    private Rectangle? _selection;
    private bool _isScanning;

    public MainWindow()
    {
        InitializeComponent();
    }

    private void SelectButton_Click(object sender, RoutedEventArgs e)
    {
        var selector = new SelectionWindow();
        if (selector.ShowDialog() == true)
        {
            _selection = selector.SelectedRegion;
            SelectionStatus.Text = $"Область: {_selection.Value.Width} × {_selection.Value.Height}";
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
        ScanButton.IsEnabled = false;
        SelectButton.IsEnabled = false;
        ScanProgress.Value = 0;
        ScanStatus.Text = "Сканирование...";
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
                Bitmap frame;
                if (useAdb)
                {
                    using var fullScreen = await CaptureAndroidFrameAsync();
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
                    await Task.Delay(interval);
            }

            ScanStatus.Text = "Анализ последовательности...";
            var result = await new TitanEngine.Core.TitanEngine().AnalyzeFilesAsync(framePaths);
            DirectionText.Text = result.Direction;
            DirectionText.Foreground = result.Direction == "BUY"
                ? System.Windows.Media.Brushes.LimeGreen
                : System.Windows.Media.Brushes.IndianRed;
            BuyText.Text = $"BUY {result.BuyPercent:F0}%";
            SellText.Text = $"SELL {result.SellPercent:F0}%";
            ExplanationText.Text = result.Explanation;
            TrendText.Text = result.Trend;
            ScanStatus.Text = "Сканирование завершено";
        }
        catch (Exception ex)
        {
            ScanStatus.Text = "Ошибка анализа";
            ExplanationText.Text = ex.Message;
        }
        finally
        {
            _isScanning = false;
            ScanButton.IsEnabled = true;
            SelectButton.IsEnabled = true;
        }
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

    private static async Task<Bitmap> CaptureAndroidFrameAsync()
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

        await using var file = File.Create(output);
        await process.StandardOutput.BaseStream.CopyToAsync(file);
        await process.WaitForExitAsync();
        if (process.ExitCode != 0)
            throw new InvalidOperationException("ADB не получил изображение экрана смартфона");
        var bitmap = new Bitmap(output);
        File.Delete(output);
        return bitmap;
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
