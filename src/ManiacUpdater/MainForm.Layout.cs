namespace ManiacUpdater;

public sealed partial class MainForm
{
    private readonly InterfaceButton packButton = new("Все моды из GitHub", ButtonTone.Primary);
    private readonly InterfaceButton profilesButton = new("Другие сборки", ButtonTone.Outline);
    private readonly Label profileStatus = new();
    private readonly ToolTip pathTips = new() { AutoPopDelay = 9000 };

    private void BuildInterface()
    {
        SuspendLayout();
        Text = "MANIAC Updater";
        if (Environment.ProcessPath is { } exe) Icon = Icon.ExtractAssociatedIcon(exe);
        StartPosition = FormStartPosition.CenterScreen;
        AutoScaleDimensions = new SizeF(96, 96);
        AutoScaleMode = AutoScaleMode.Dpi;
        ClientSize = new Size(1080, 736);
        MinimumSize = new Size(870, 690);
        BackColor = Theme.Window;
        ForeColor = Theme.Text;
        Font = Theme.Font(10);

        if (OperatingSystem.IsWindowsVersionAtLeast(10, 0, 17763))
        {
            HandleCreated += (_, _) =>
            {
                var dark = 1;
                _ = DwmSetWindowAttribute(Handle, 20, ref dark, sizeof(int));
            };
        }

        var layout = new TableLayoutPanel
        {
            Dock = DockStyle.Fill,
            Padding = new Padding(28, 8, 28, 19),
            ColumnCount = 1,
            RowCount = 6,
            Margin = Padding.Empty
        };
        layout.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
        layout.RowStyles.Add(new RowStyle(SizeType.Absolute, 69));
        layout.RowStyles.Add(new RowStyle(SizeType.Absolute, 213));
        layout.RowStyles.Add(new RowStyle(SizeType.Absolute, 16));
        layout.RowStyles.Add(new RowStyle(SizeType.Percent, 100));
        layout.RowStyles.Add(new RowStyle(SizeType.Absolute, 13));
        layout.RowStyles.Add(new RowStyle(SizeType.Absolute, 53));
        Controls.Add(layout);

        layout.Controls.Add(BuildHeader(), 0, 0);
        layout.Controls.Add(BuildHero(), 0, 1);

        var cards = new TableLayoutPanel { Dock = DockStyle.Fill, Margin = Padding.Empty, ColumnCount = 3, RowCount = 1 };
        cards.RowStyles.Add(new RowStyle(SizeType.Percent, 100));
        cards.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 48));
        cards.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, 16));
        cards.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 52));
        cards.Controls.Add(BuildPaths(), 0, 0);
        cards.Controls.Add(BuildActivity(), 2, 0);
        layout.Controls.Add(cards, 0, 3);

        layout.Controls.Add(BuildAppUpdates(), 0, 5);
        packButton.Click += async (_, _) => await UpdateMods(includePack: true);
        var profiles = new ContextMenuStrip();
        profiles.Items.Add("Контр крафт", null, async (_, _) => await InstallProfileAsync("counter-craft", "Контр крафт"));
        profiles.Items.Add("Китчен", null, async (_, _) => await InstallProfileAsync("kitchen", "Китчен"));
        profilesButton.Click += (_, _) => profiles.Show(profilesButton, new Point(0, profilesButton.Height));
        Disposed += (_, _) => profiles.Dispose();

        foreach (var box in new[] { modsBox, gameBox, launcherBox })
            box.TextChanged += (_, _) => pathTips.SetToolTip(box, box.Text);
        modsBox.TextChanged += (_, _) => RefreshProfileStatus();
        RefreshProfileStatus();
        Disposed += (_, _) => pathTips.Dispose();
        ResumeLayout(performLayout: true);
    }

    private Control BuildHeader()
    {
        var header = new Panel { Dock = DockStyle.Fill, Margin = Padding.Empty };
        var mark = new BrandMark { Location = new Point(1, 13), Size = new Size(40, 40), TabStop = false };
        var title = Theme.Label("MANIAC", 17, Theme.Text, bold: true);
        title.Location = new Point(52, 9);
        var subtitle = Theme.Label("UPDATER", 8.5f, Theme.Muted, bold: true);
        subtitle.Location = new Point(54, 39);
        profileStatus.Font = Theme.Font(9, bold: true);
        profileStatus.TextAlign = ContentAlignment.MiddleRight;
        profileStatus.Anchor = AnchorStyles.Top | AnchorStyles.Right;
        profileStatus.Size = new Size(245, 35);
        profileStatus.Location = new Point(header.ClientSize.Width - profileStatus.Width, 15);
        header.Controls.AddRange([mark, title, subtitle, profileStatus]);
        return header;
    }

    private Control BuildHero()
    {
        var hero = new HeroPanel { Dock = DockStyle.Fill, Margin = Padding.Empty };
        var environment = Theme.Label("MINECRAFT JAVA  /  FORGE 1.20.1", 9, Theme.Accent, bold: true);
        environment.Location = new Point(25, 20);
        var heading = Theme.Label("Обновление модов", 31, Theme.Text, bold: true);
        heading.Location = new Point(22, 38);
        var description = Theme.Label(
            "MANIAC, Maniac Lives и сборки модов из GitHub", 11, Theme.Muted);
        description.Location = new Point(25, 98);
        updateButton.Location = new Point(26, 150);
        updateButton.Size = new Size(224, 41);
        packButton.Location = new Point(260, 150);
        packButton.Size = new Size(176, 41);
        profilesButton.Location = new Point(446, 150);
        profilesButton.Size = new Size(158, 41);
        hero.Controls.AddRange([environment, heading, description, updateButton, packButton, profilesButton]);
        return hero;
    }

    private Control BuildPaths()
    {
        var card = new SurfacePanel { Dock = DockStyle.Fill, Margin = Padding.Empty, Padding = new Padding(19, 13, 19, 15) };
        var grid = new TableLayoutPanel
        {
            Dock = DockStyle.Fill,
            BackColor = Color.Transparent,
            Margin = Padding.Empty,
            ColumnCount = 1,
            RowCount = 6
        };
        grid.RowStyles.Add(new RowStyle(SizeType.Absolute, 43));
        for (var i = 0; i < 3; i++)
            grid.RowStyles.Add(new RowStyle(SizeType.Absolute, 60));
        grid.RowStyles.Add(new RowStyle(SizeType.Percent, 100));
        grid.RowStyles.Add(new RowStyle(SizeType.Absolute, 34));
        var heading = Theme.Label("Профиль Minecraft", 17, Theme.Text, bold: true);
        heading.Margin = Padding.Empty;
        grid.Controls.Add(heading, 0, 0);
        grid.Controls.Add(BuildPathRow("Папка модов", "Выберите папку mods", modsBox, SelectMods), 0, 1);
        grid.Controls.Add(BuildPathRow("Папка игры", "Определяется по папке mods", gameBox, SelectGame), 0, 2);
        grid.Controls.Add(BuildPathRow("Файл лаунчера", "Укажите .exe лаунчера", launcherBox, SelectLauncher), 0, 3);
        launchButton.Anchor = AnchorStyles.Left | AnchorStyles.Top;
        launchButton.Size = new Size(164, 34);
        launchButton.Margin = Padding.Empty;
        grid.Controls.Add(launchButton, 0, 5);
        card.Controls.Add(grid);
        return card;
    }

    private Control BuildPathRow(string label, string placeholder, TextBox box, Action browse)
    {
        var grid = new TableLayoutPanel
        {
            Dock = DockStyle.Fill,
            BackColor = Color.Transparent,
            Margin = Padding.Empty,
            ColumnCount = 2,
            RowCount = 2
        };
        grid.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
        grid.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, 88));
        grid.RowStyles.Add(new RowStyle(SizeType.Absolute, 21));
        grid.RowStyles.Add(new RowStyle(SizeType.Absolute, 32));
        var caption = Theme.Label(label, 9.5f, Theme.Muted);
        caption.Margin = Padding.Empty;
        grid.Controls.Add(caption, 0, 0);
        grid.SetColumnSpan(caption, 2);
        var field = new SurfacePanel
        {
            FillColor = Theme.Field,
            CornerRadius = 7,
            Dock = DockStyle.Fill,
            Margin = new Padding(0, 0, 8, 0),
            Padding = new Padding(8, 6, 8, 5)
        };
        box.Dock = DockStyle.Fill;
        box.BorderStyle = BorderStyle.None;
        box.ReadOnly = true;
        box.BackColor = Theme.Field;
        box.ForeColor = Theme.Text;
        box.PlaceholderText = placeholder;
        box.Font = Theme.Font(9);
        box.AccessibleName = label;
        field.Controls.Add(box);
        grid.Controls.Add(field, 0, 1);
        var selectButton = new InterfaceButton("Выбрать", ButtonTone.Secondary)
        {
            Dock = DockStyle.Fill,
            Margin = Padding.Empty,
            AccessibleName = "Выбрать: " + label.ToLowerInvariant()
        };
        selectButton.Click += (_, _) => browse();
        grid.Controls.Add(selectButton, 1, 1);
        return grid;
    }

    private Control BuildActivity()
    {
        var card = new SurfacePanel { Dock = DockStyle.Fill, Margin = Padding.Empty, Padding = new Padding(19, 13, 19, 15) };
        var grid = new TableLayoutPanel
        {
            Dock = DockStyle.Fill,
            BackColor = Color.Transparent,
            Margin = Padding.Empty,
            ColumnCount = 2,
            RowCount = 3
        };
        grid.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
        grid.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, 125));
        grid.RowStyles.Add(new RowStyle(SizeType.Absolute, 43));
        grid.RowStyles.Add(new RowStyle(SizeType.Percent, 100));
        grid.RowStyles.Add(new RowStyle(SizeType.Absolute, 29));
        var heading = Theme.Label("Журнал", 17, Theme.Text, bold: true);
        heading.Margin = Padding.Empty;
        grid.Controls.Add(heading, 0, 0);
        logButton.Dock = DockStyle.Fill;
        logButton.Margin = new Padding(0, 1, 0, 8);
        grid.Controls.Add(logButton, 1, 0);

        var field = new SurfacePanel
        {
            FillColor = Theme.Field, CornerRadius = 9, Dock = DockStyle.Fill, Margin = Padding.Empty,
            Padding = new Padding(10, 9, 8, 9)
        };
        output.Font = Theme.Font(9);
        output.BackColor = Theme.Field;
        output.ForeColor = Theme.Text;
        output.BorderStyle = BorderStyle.None;
        output.Dock = DockStyle.Fill;
        output.AccessibleName = "Журнал операций";
        field.Controls.Add(output);
        grid.Controls.Add(field, 0, 1);
        grid.SetColumnSpan(field, 2);
        status.AutoSize = false;
        status.Dock = DockStyle.Fill;
        status.AutoEllipsis = true;
        status.Margin = new Padding(1, 6, 0, 0);
        status.TextAlign = ContentAlignment.MiddleLeft;
        status.Font = Theme.Font(9.5f, bold: true);
        status.ForeColor = Theme.Accent;
        status.BackColor = Color.Transparent;
        status.TextChanged += (_, _) => pathTips.SetToolTip(status, status.Text);
        grid.Controls.Add(status, 0, 2);
        grid.SetColumnSpan(status, 2);
        card.Controls.Add(grid);
        return card;
    }

    private Control BuildAppUpdates()
    {
        var card = new SurfacePanel { Dock = DockStyle.Fill, Margin = Padding.Empty, CornerRadius = 10, Padding = new Padding(13, 9, 9, 9) };
        var actions = new FlowLayoutPanel
        {
            BackColor = Color.Transparent, Dock = DockStyle.Right, AutoSize = true,
            WrapContents = false, Margin = Padding.Empty, Padding = Padding.Empty
        };
        checkAppUpdateButton.Size = new Size(156, 34);
        installAppUpdateButton.Size = new Size(148, 34);
        startPostUpdateTestButton.Size = new Size(156, 34);
        foreach (var button in new[] { checkAppUpdateButton, installAppUpdateButton, startPostUpdateTestButton })
        {
            button.Margin = new Padding(7, 0, 0, 0);
            actions.Controls.Add(button);
        }

        appUpdateStatus.AutoSize = false;
        appUpdateStatus.Dock = DockStyle.Fill;
        appUpdateStatus.AutoEllipsis = true;
        appUpdateStatus.Margin = Padding.Empty;
        appUpdateStatus.TextAlign = ContentAlignment.MiddleLeft;
        appUpdateStatus.ForeColor = Theme.Muted;
        appUpdateStatus.Font = Theme.Font(9.5f);
        appUpdateStatus.BackColor = Color.Transparent;
        appUpdateStatus.TextChanged += (_, _) => pathTips.SetToolTip(appUpdateStatus, appUpdateStatus.Text);
        card.Controls.Add(appUpdateStatus);
        card.Controls.Add(actions);
        return card;
    }

    private void RefreshProfileStatus()
    {
        var available = Directory.Exists(modsBox.Text);
        profileStatus.Text = available ? "●  Профиль выбран" : "○  Выберите папку mods";
        profileStatus.ForeColor = available ? Theme.Success : Theme.Muted;
    }

    [System.Runtime.InteropServices.DllImport("dwmapi.dll")]
    private static extern int DwmSetWindowAttribute(IntPtr handle, int attribute, ref int value, int size);
}
