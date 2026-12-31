using System.Drawing;
using System.Windows;
using System.Windows.Input;
using System.Windows.Shapes;
using DrawingRectangle = System.Drawing.Rectangle;
using WpfPoint = System.Windows.Point;

namespace TitanEngine.Windows;

public partial class SelectionWindow : Window
{
    private WpfPoint _start;
    private bool _dragging;
    public DrawingRectangle SelectedRegion { get; private set; }

    public SelectionWindow()
    {
        InitializeComponent();
        Left = SystemParameters.VirtualScreenLeft;
        Top = SystemParameters.VirtualScreenTop;
        Width = SystemParameters.VirtualScreenWidth;
        Height = SystemParameters.VirtualScreenHeight;
    }

    private void Window_MouseLeftButtonDown(object sender, MouseButtonEventArgs e)
    {
        _start = e.GetPosition(this);
        _dragging = true;
        CaptureMouse();
        System.Windows.Controls.Canvas.SetLeft(SelectionBox, _start.X);
        System.Windows.Controls.Canvas.SetTop(SelectionBox, _start.Y);
        SelectionBox.Width = 0;
        SelectionBox.Height = 0;
        SelectionBox.Visibility = Visibility.Visible;
    }

    private void Window_MouseMove(object sender, MouseEventArgs e)
    {
        if (!_dragging) return;
        var current = e.GetPosition(this);
        var left = Math.Min(_start.X, current.X);
        var top = Math.Min(_start.Y, current.Y);
        var width = Math.Abs(current.X - _start.X);
        var height = Math.Abs(current.Y - _start.Y);
        System.Windows.Controls.Canvas.SetLeft(SelectionBox, left);
        System.Windows.Controls.Canvas.SetTop(SelectionBox, top);
        SelectionBox.Width = width;
        SelectionBox.Height = height;
    }

    private void Window_MouseLeftButtonUp(object sender, MouseButtonEventArgs e)
    {
        if (!_dragging) return;
        _dragging = false;
        ReleaseMouseCapture();
        var current = e.GetPosition(this);
        var left = Math.Min(_start.X, current.X);
        var top = Math.Min(_start.Y, current.Y);
        var width = Math.Max(1, (int)Math.Abs(current.X - _start.X));
        var height = Math.Max(1, (int)Math.Abs(current.Y - _start.Y));
        SelectedRegion = new DrawingRectangle(
            (int)Math.Round(SystemParameters.VirtualScreenLeft + left),
            (int)Math.Round(SystemParameters.VirtualScreenTop + top),
            width, height);
        DialogResult = true;
    }
}
