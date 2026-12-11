using System.Diagnostics;

namespace ManiacUpdater;

internal sealed class ModPackDialog : Form
{
    private readonly CheckedListBox selection;
    private readonly Label summary;
    private readonly InterfaceButton install;
    private readonly int modCount;
    private bool changingSelection;

    internal IReadOnlyList<PackMod> SelectedMods => selection.CheckedItems
        .Cast<PackMod>()
        .ToArray();

    internal ModPackDialog(string modsDirectory, GitHubModPack pack)
    {
        Text = "Сборка модов";
        var mods = pack.Mods;
        modCount = mods.Count;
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

        var layout = new TableLayoutPanel
        {
            Dock = DockStyle.Fill, Padding = new Padding(23, 16, 23, 15), ColumnCount = 1, RowCount = 8
        };
        layout.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
        layout.RowStyles.Add(new RowStyle(SizeType.Absolute, 41));
        layout.RowStyles.Add(new RowStyle(SizeType.Absolute, 26));
        layout.RowStyles.Add(new RowStyle(SizeType.Absolute, 23));
        layout.RowStyles.Add(new RowStyle(SizeType.Absolute, 46));
        layout.RowStyles.Add(new RowStyle(SizeType.Percent, 100));
        layout.RowStyles.Add(new RowStyle(SizeType.Absolute, 32));
        layout.RowStyles.Add(new RowStyle(SizeType.Absolute, 7));
        layout.RowStyles.Add(new RowStyle(SizeType.Absolute, 40));
        Controls.Add(layout);

        var heading = Theme.Label(pack.Title, 20, Theme.Text, bold: true);
        heading.AutoSize = false;
        heading.Dock = DockStyle.Fill;
        heading.AutoEllipsis = true;
        heading.Margin = Padding.Empty;
        layout.Controls.Add(heading, 0, 0);
        var description = Theme.Label("Игровой клиент Minecraft 1.20.1 · Forge", 10, Theme.Muted);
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

        var tools = new FlowLayoutPanel { Dock = DockStyle.Fill, Margin = Padding.Empty, WrapContents = false };
        var all = new InterfaceButton("Выбрать все", ButtonTone.Secondary) { Size = new Size(108, 32), Margin = new Padding(0, 5, 6, 0) };
        var none = new InterfaceButton("Снять выбор", ButtonTone.Secondary) { Size = new Size(105, 32), Margin = new Padding(0, 5, 6, 0) };
        var source = new InterfaceButton("Открыть GitHub ↗", ButtonTone.Secondary)
        {
            Size = new Size(180, 32), Margin = new Padding(0, 5, 0, 0)
        };
        tools.Controls.AddRange([all, none, source]);
        layout.Controls.Add(tools, 0, 3);

        var listPanel = new SurfacePanel { Dock = DockStyle.Fill, Margin = Padding.Empty, FillColor = Theme.Field, Padding = new Padding(11, 6, 8, 6) };
        selection = new CheckedListBox
        {
            Dock = DockStyle.Fill, CheckOnClick = true, IntegralHeight = false, BorderStyle = BorderStyle.None,
            BackColor = Theme.Field, ForeColor = Theme.Text, Font = Theme.Font(10), AccessibleName = "Моды сборки"
        };
        foreach (var mod in mods)
            selection.Items.Add(mod, true);
        listPanel.Controls.Add(selection);
        layout.Controls.Add(listPanel, 0, 4);

        summary = Theme.Label("", 9.5f, Theme.Muted);
        summary.Margin = new Padding(1, 8, 0, 0);
        layout.Controls.Add(summary, 0, 5);

        var actions = new FlowLayoutPanel
        {
            Dock = DockStyle.Fill, FlowDirection = FlowDirection.RightToLeft, WrapContents = false, Margin = Padding.Empty
        };
        install = new InterfaceButton("Установить выбранные", ButtonTone.Primary)
        {
            Size = new Size(180, 39), Margin = Padding.Empty, DialogResult = DialogResult.OK
        };
        var cancel = new InterfaceButton("Отмена", ButtonTone.Secondary)
        {
            Size = new Size(90, 39), Margin = new Padding(0, 0, 8, 0), DialogResult = DialogResult.Cancel
        };
        actions.Controls.AddRange([install, cancel]);
        layout.Controls.Add(actions, 0, 7);
        CancelButton = cancel;

        all.Click += (_, _) => SetAll(true);
        none.Click += (_, _) => SetAll(false);
        source.Click += (_, _) =>
        {
            try { Process.Start(new ProcessStartInfo(GitHubModPack.ReleasesUrl) { UseShellExecute = true }); }
            catch (Exception ex)
            {
                MessageBox.Show(this, ex.Message, "Не удалось открыть GitHub", MessageBoxButtons.OK, MessageBoxIcon.Warning);
            }
        };
        selection.ItemCheck += (_, e) =>
        {
            if (changingSelection) return;
            var count = selection.CheckedItems.Count;
            if (e.CurrentValue != e.NewValue) count += e.NewValue == CheckState.Checked ? 1 : -1;
            RefreshSelection(count);
        };
        RefreshSelection(selection.CheckedItems.Count);
    }

    private void SetAll(bool selected)
    {
        changingSelection = true;
        selection.BeginUpdate();
        try
        {
            for (var index = 0; index < selection.Items.Count; index++)
                selection.SetItemChecked(index, selected);
        }
        finally
        {
            selection.EndUpdate();
            changingSelection = false;
        }
        RefreshSelection(selection.CheckedItems.Count);
    }

    private void RefreshSelection(int count)
    {
        summary.Text = $"Выбрано {count} из {modCount} · Совпадающие моды будут пропущены";
        install.Enabled = count > 0;
    }
}
