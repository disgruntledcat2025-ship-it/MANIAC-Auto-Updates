using System.Diagnostics;

namespace ManiacUpdater;

internal sealed class ModPackDialog : Form
{
    internal ModPackDialog(string modsDirectory, IReadOnlyList<string> managedMods, GitHubModPack pack)
    {
        DoubleBuffered = true;
        Text = managedMods.Count == 0 ? pack.Title : "Все моды из GitHub";
        var packMods = pack.Mods;
        var count = managedMods.Count + packMods.Count;
        StartPosition = FormStartPosition.CenterParent;
        AutoScaleDimensions = new SizeF(96, 96);
        AutoScaleMode = AutoScaleMode.Dpi;
        ClientSize = new Size(625, 552);
        MinimumSize = new Size(520, 440);
        MaximizeBox = false;
        MinimizeBox = false;
        ShowInTaskbar = false;
        BackColor = Theme.Window;
        ForeColor = Theme.Text;
        Font = Theme.Font(10);

        var layout = new BufferedLayout
        {
            Dock = DockStyle.Fill, Padding = new Padding(23, 16, 23, 15), ColumnCount = 1, RowCount = 7
        };
        layout.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
        layout.RowStyles.Add(new RowStyle(SizeType.Absolute, 41));
        layout.RowStyles.Add(new RowStyle(SizeType.Absolute, 26));
        layout.RowStyles.Add(new RowStyle(SizeType.Absolute, 30));
        layout.RowStyles.Add(new RowStyle(SizeType.Percent, 100));
        layout.RowStyles.Add(new RowStyle(SizeType.Absolute, 31));
        layout.RowStyles.Add(new RowStyle(SizeType.Absolute, 8));
        layout.RowStyles.Add(new RowStyle(SizeType.Absolute, 40));
        Controls.Add(layout);

        var heading = Theme.Label(Text, 20, Theme.Text, bold: true);
        heading.Margin = Padding.Empty;
        layout.Controls.Add(heading, 0, 0);
        var description = Theme.Label($"Minecraft 1.20.1 · Forge · {count} модов", 10, Theme.Muted);
        description.Margin = Padding.Empty;
        layout.Controls.Add(description, 0, 1);
        var destination = new Label
        {
            Text = modsDirectory, AutoEllipsis = true, Dock = DockStyle.Fill, Margin = Padding.Empty,
            Font = Theme.Font(9), ForeColor = Theme.Accent
        };
        layout.Controls.Add(destination, 0, 2);
        var tips = new ToolTip();
        tips.SetToolTip(destination, modsDirectory);
        Disposed += (_, _) => tips.Dispose();

        var listPanel = new SurfacePanel
        {
            Dock = DockStyle.Fill, Margin = Padding.Empty, FillColor = Theme.Field,
            Padding = new Padding(11, 6, 8, 6)
        };
        var mods = new TreeView
        {
            Dock = DockStyle.Fill, BorderStyle = BorderStyle.None, ShowLines = false,
            BackColor = Theme.Field, ForeColor = Theme.Text, Font = Theme.Font(10),
            AccessibleName = "Все моды из GitHub"
        };
        if (managedMods.Count != 0)
            mods.Nodes.Add(new TreeNode($"Обновляемые моды ({managedMods.Count})",
                managedMods.Select(name => new TreeNode(name)).ToArray()));
        mods.Nodes.Add(new TreeNode($"{pack.Title} ({packMods.Count})",
            packMods.Select(mod => new TreeNode(mod.Name)).ToArray()));
        mods.ExpandAll();
        if (mods.Nodes.Count > 0) mods.TopNode = mods.Nodes[0];
        listPanel.Controls.Add(mods);
        layout.Controls.Add(listPanel, 0, 3);

        var summary = Theme.Label("Совпадающие моды из сборки будут пропущены.", 9.5f, Theme.Muted);
        summary.Margin = new Padding(1, 8, 0, 0);
        layout.Controls.Add(summary, 0, 4);

        var actions = new FlowLayoutPanel
        {
            Dock = DockStyle.Fill, FlowDirection = FlowDirection.RightToLeft, WrapContents = false, Margin = Padding.Empty
        };
        var install = new InterfaceButton("Установить все", ButtonTone.Primary)
        {
            Size = new Size(160, 39), Margin = Padding.Empty, DialogResult = DialogResult.OK
        };
        var cancel = new InterfaceButton("Отмена", ButtonTone.Secondary)
        {
            Size = new Size(90, 39), Margin = new Padding(0, 0, 8, 0), DialogResult = DialogResult.Cancel
        };
        var releases = new InterfaceButton("Открыть GitHub ↗", ButtonTone.Secondary)
        {
            Size = new Size(154, 39), Margin = new Padding(0, 0, 8, 0)
        };
        actions.Controls.AddRange([install, cancel, releases]);
        layout.Controls.Add(actions, 0, 6);
        CancelButton = cancel;

        releases.Click += (_, _) =>
        {
            try { Process.Start(new ProcessStartInfo(GitHubModPack.ReleasesUrl) { UseShellExecute = true }); }
            catch (Exception ex)
            {
                MessageBox.Show(this, ex.Message, "Не удалось открыть GitHub", MessageBoxButtons.OK, MessageBoxIcon.Warning);
            }
        };
    }
}
