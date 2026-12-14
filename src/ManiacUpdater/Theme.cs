using System.Drawing.Drawing2D;

namespace ManiacUpdater;

internal static class Theme
{
    internal static readonly Color Window = Color.FromArgb(17, 18, 24);
    internal static readonly Color Panel = Color.FromArgb(25, 27, 36);
    internal static readonly Color Field = Color.FromArgb(19, 20, 28);
    internal static readonly Color Border = Color.FromArgb(49, 51, 65);
    internal static readonly Color Text = Color.FromArgb(246, 245, 251);
    internal static readonly Color Muted = Color.FromArgb(180, 183, 199);
    internal static readonly Color Accent = Color.FromArgb(255, 166, 112);
    internal static readonly Color Success = Color.FromArgb(148, 222, 181);

    internal static Font Font(float size, bool bold = false) =>
        new("Segoe UI", size, bold ? FontStyle.Bold : FontStyle.Regular);

    internal static Label Label(string value, float size, Color foreground, bool bold = false) => new()
    {
        Text = value, AutoSize = true, Font = Font(size, bold),
        ForeColor = foreground, BackColor = Color.Transparent
    };

    internal static GraphicsPath Rounded(RectangleF rectangle, float radius)
    {
        var diameter = Math.Min(2 * radius, Math.Min(rectangle.Width, rectangle.Height));
        var path = new GraphicsPath();
        path.AddArc(rectangle.Left, rectangle.Top, diameter, diameter, 180, 90);
        path.AddArc(rectangle.Right - diameter, rectangle.Top, diameter, diameter, 270, 90);
        path.AddArc(rectangle.Right - diameter, rectangle.Bottom - diameter, diameter, diameter, 0, 90);
        path.AddArc(rectangle.Left, rectangle.Bottom - diameter, diameter, diameter, 90, 90);
        path.CloseFigure();
        return path;
    }
}

internal sealed class BufferedLayout : TableLayoutPanel
{
    internal BufferedLayout() => DoubleBuffered = true;
}

internal class SurfacePanel : Panel
{
    internal Color FillColor { get; set; } = Theme.Panel;
    internal int CornerRadius { get; set; } = 14;

    internal SurfacePanel()
    {
        DoubleBuffered = true;
        ResizeRedraw = true;
        BackColor = Color.Transparent;
    }

    protected override void OnPaintBackground(PaintEventArgs e)
    {
        base.OnPaintBackground(e);
        if (ClientSize.Width < 2 || ClientSize.Height < 2) return;

        e.Graphics.SmoothingMode = SmoothingMode.AntiAlias;
        using var shape = Theme.Rounded(new RectangleF(0.5f, 0.5f, Width - 1, Height - 1), CornerRadius);
        using var fill = CreateFill();
        var state = e.Graphics.Save();
        e.Graphics.SetClip(shape, CombineMode.Intersect);
        e.Graphics.FillPath(fill, shape);
        PaintSurface(e.Graphics);
        e.Graphics.Restore(state);
        using var border = new Pen(Theme.Border);
        e.Graphics.DrawPath(border, shape);
    }

    protected virtual Brush CreateFill() => new SolidBrush(FillColor);
    protected virtual void PaintSurface(Graphics graphics) { }
}

internal sealed class BrandMark : Control
{
    internal BrandMark()
    {
        SetStyle(ControlStyles.SupportsTransparentBackColor | ControlStyles.OptimizedDoubleBuffer, true);
        BackColor = Color.Transparent;
    }

    protected override void OnPaint(PaintEventArgs e)
    {
        e.Graphics.SmoothingMode = SmoothingMode.AntiAlias;
        e.Graphics.ScaleTransform(Width / 40f, Height / 40f);
        using var path = Theme.Rounded(new RectangleF(0.5f, 0.5f, 39, 39), 11);
        using var background = new SolidBrush(Theme.Accent);
        using var symbol = new SolidBrush(Color.FromArgb(37, 22, 22));
        e.Graphics.FillPath(background, path);
        Point[] letter =
        [
            new(8, 29), new(8, 12), new(13, 12), new(20, 20), new(27, 12),
            new(32, 12), new(32, 29), new(27, 29), new(27, 20), new(20, 27), new(13, 20), new(13, 29)
        ];
        e.Graphics.FillPolygon(symbol, letter);
    }
}

internal sealed class HeroPanel : SurfacePanel
{
    private Bitmap? artwork;
    private int artworkDpi;

    internal HeroPanel() => CornerRadius = 16;

    protected override Brush CreateFill() => new LinearGradientBrush(ClientRectangle,
        Color.FromArgb(37, 27, 37), Color.FromArgb(26, 26, 38), 8);

    protected override void PaintSurface(Graphics graphics)
    {
        var scale = DeviceDpi / 96f;
        var halfWidth = (int)Math.Ceiling(174 * scale);
        var halfHeight = (int)Math.Ceiling(130 * scale);
        var bounds = new Rectangle(
            (int)Math.Round(Width - 214 * scale) - halfWidth,
            (int)Math.Round(Height * 0.51f) - halfHeight,
            halfWidth * 2, halfHeight * 2);
        if (!graphics.IsVisible(bounds)) return;

        if (artwork is null || artworkDpi != DeviceDpi)
        {
            artwork?.Dispose();
            artwork = new Bitmap(bounds.Width, bounds.Height, System.Drawing.Imaging.PixelFormat.Format32bppPArgb);
            artworkDpi = DeviceDpi;
            using var canvas = Graphics.FromImage(artwork);
            canvas.SmoothingMode = SmoothingMode.AntiAlias;
            canvas.TranslateTransform(halfWidth, halfHeight);
            canvas.ScaleTransform(scale, scale);
            DrawArtwork(canvas);
        }

        graphics.DrawImageUnscaled(artwork, bounds.Location);
    }

    protected override void Dispose(bool disposing)
    {
        if (disposing)
        {
            artwork?.Dispose();
            artwork = null;
        }
        base.Dispose(disposing);
    }

    private static void DrawArtwork(Graphics graphics)
    {
        using var halo = new Pen(Color.FromArgb(45, 237, 129, 111), 1);
        using var outerHalo = new Pen(Color.FromArgb(23, 237, 129, 111), 1);
        graphics.DrawEllipse(outerHalo, -152, -103, 304, 206);
        graphics.DrawEllipse(halo, -111, -80, 222, 160);
        graphics.DrawEllipse(outerHalo, -172, -127, 344, 254);
        using var guide = new Pen(Color.FromArgb(38, 207, 135, 178), 1);
        graphics.DrawLine(guide, -183, 0, 182, 0);
        graphics.DrawLine(guide, 0, -103, 0, 102);

        DrawBlock(graphics, -83, 13, 22, color: Color.FromArgb(106, 77, 117), lit: false);
        DrawBlock(graphics, 91, -43, 16, color: Color.FromArgb(112, 80, 115), lit: false);
        DrawBlock(graphics, 57, 55, 13, color: Color.FromArgb(160, 83, 90), lit: false);
        DrawBlock(graphics, -43, -55, 11, color: Color.FromArgb(139, 90, 120), lit: false);
        DrawBlock(graphics, 0, -4, 56, color: Theme.Accent, lit: true);

        using var sparkle = new SolidBrush(Color.FromArgb(173, 255, 164, 124));
        graphics.FillRectangle(sparkle, -116, -41, 3, 3);
        graphics.FillRectangle(sparkle, 122, 18, 4, 4);
        graphics.FillRectangle(sparkle, 30, -69, 3, 3);
        graphics.FillRectangle(sparkle, -62, 69, 3, 3);
    }

    private static void DrawBlock(Graphics graphics, float x, float y, float side, Color color, bool lit)
    {
        var half = side * 0.49f;
        var depth = side * 0.92f;
        var top = new PointF(x, y - half);
        var right = new PointF(x + side, y);
        var front = new PointF(x, y + half);
        var left = new PointF(x - side, y);
        var lower = new PointF(x, front.Y + depth);
        var leftLower = new PointF(left.X, left.Y + depth);
        var rightLower = new PointF(right.X, right.Y + depth);
        PointF[] topFace = [top, right, front, left];
        PointF[] leftFace = [left, front, lower, leftLower];
        PointF[] rightFace = [front, right, rightLower, lower];

        using var surface = new SolidBrush(color);
        using var shadow = new SolidBrush(lit ? Color.FromArgb(148, 62, 83) : Color.FromArgb(61, 43, 78));
        using var sideFill = new SolidBrush(lit ? Color.FromArgb(210, 99, 92) : Color.FromArgb(75, 54, 94));
        graphics.FillPolygon(shadow, leftFace);
        graphics.FillPolygon(sideFill, rightFace);
        graphics.FillPolygon(surface, topFace);
        using var outline = new Pen(lit ? Color.FromArgb(255, 190, 149) : Color.FromArgb(140, 108, 146), 1);
        graphics.DrawPolygon(outline, topFace);
        if (!lit) return;

        using var seam = new Pen(Color.FromArgb(76, 80, 39, 65), 1);
        for (var i = 1; i < 6; i++)
        {
            var t = i / 6f;
            graphics.DrawLine(seam, Split(left, front, t), Split(top, right, t));
            graphics.DrawLine(seam, Split(left, top, t), Split(front, right, t));
            graphics.DrawLine(seam, Split(left, front, t), Split(leftLower, lower, t));
            graphics.DrawLine(seam, Split(front, right, t), Split(lower, rightLower, t));
            graphics.DrawLine(seam, Split(left, leftLower, t), Split(front, lower, t));
            graphics.DrawLine(seam, Split(front, lower, t), Split(right, rightLower, t));
        }

        using var glow = new Pen(Color.FromArgb(220, 255, 202, 153), 2);
        graphics.DrawLines(glow,
        [
            Split(left, front, .19f), Split(left, front, .5f),
            new(x - side * .5f, y + depth * .49f), new(x - side * .24f, y + depth * .70f),
            new(x - side * .24f, y + depth * .88f)
        ]);
    }

    private static PointF Split(PointF start, PointF end, float fraction) =>
        new(start.X + (end.X - start.X) * fraction, start.Y + (end.Y - start.Y) * fraction);
}

internal enum ButtonTone { Primary, Secondary, Outline }

internal sealed class InterfaceButton : Button
{
    private readonly ButtonTone tone;
    private bool hovered;
    private bool pressed;

    internal InterfaceButton(string text, ButtonTone tone)
    {
        Text = text;
        this.tone = tone;
        Font = Theme.Font(9.5f, bold: true);
        FlatStyle = FlatStyle.Flat;
        FlatAppearance.BorderSize = 0;
        SetStyle(ControlStyles.SupportsTransparentBackColor | ControlStyles.OptimizedDoubleBuffer |
                 ControlStyles.ResizeRedraw, true);
        BackColor = Color.Transparent;
        Cursor = Cursors.Hand;
    }

    protected override void OnMouseEnter(EventArgs e) { base.OnMouseEnter(e); hovered = true; Invalidate(); }
    protected override void OnMouseLeave(EventArgs e) { base.OnMouseLeave(e); hovered = false; pressed = false; Invalidate(); }
    protected override void OnMouseDown(MouseEventArgs e) { base.OnMouseDown(e); pressed = e.Button == MouseButtons.Left; Invalidate(); }
    protected override void OnMouseUp(MouseEventArgs e) { base.OnMouseUp(e); pressed = false; Invalidate(); }

    protected override void OnPaint(PaintEventArgs e)
    {
        if (ClientSize.Width < 3 || ClientSize.Height < 3) return;
        var graphics = e.Graphics;
        graphics.SmoothingMode = SmoothingMode.AntiAlias;
        var primary = tone == ButtonTone.Primary;
        var background = tone switch
        {
            ButtonTone.Primary => Theme.Accent,
            ButtonTone.Outline => Color.FromArgb(56, 38, 51),
            _ => Color.FromArgb(34, 36, 48)
        };
        if (!Enabled) background = Color.FromArgb(28, 30, 40);
        else if (pressed) background = ControlPaint.Dark(background, .14f);
        else if (hovered) background = ControlPaint.Light(background, .19f);
        var borderColor = primary && Enabled ? background :
            tone == ButtonTone.Outline && Enabled ? Color.FromArgb(123, 80, 82) : Theme.Border;
        using var shape = Theme.Rounded(new RectangleF(.5f, .5f, Width - 1, Height - 1), 8);
        using var fill = new SolidBrush(background);
        using var border = new Pen(borderColor);
        graphics.FillPath(fill, shape);
        graphics.DrawPath(border, shape);

        var textColor = !Enabled ? Color.FromArgb(126, 128, 146) :
            primary ? Color.FromArgb(36, 24, 26) : Theme.Text;
        TextRenderer.DrawText(graphics, Text, Font, ClientRectangle, textColor,
            TextFormatFlags.HorizontalCenter | TextFormatFlags.VerticalCenter |
            TextFormatFlags.SingleLine | TextFormatFlags.EndEllipsis | TextFormatFlags.NoPrefix);
        if (Focused && ShowFocusCues)
            ControlPaint.DrawFocusRectangle(graphics, Rectangle.Inflate(ClientRectangle, -5, -5), textColor, background);
    }
}
