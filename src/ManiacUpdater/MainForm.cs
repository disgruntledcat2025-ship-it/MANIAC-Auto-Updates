using System.Diagnostics;
using System.Net.Http.Json;
using System.Security.Cryptography;
using System.Text.Json;

namespace ManiacUpdater;

public sealed class MainForm : Form
{
    private const string ManifestUrl = "https://raw.githubusercontent.com/disgruntledcat2025-ship-it/MANIAC-Auto-Updates/main/manifest.json";
    private readonly TextBox modsBox = new() { Width = 480 };
    private readonly TextBox gameBox = new() { Width = 480 };
    private readonly TextBox launcherBox = new() { Width = 480 };
    private readonly Label status = new() { AutoSize = true, Text = "Готово к работе." };
    private readonly TextBox output = new() { Multiline = true, ReadOnly = true, ScrollBars = ScrollBars.Vertical, Width = 650, Height = 210 };
    private readonly Button updateButton = new() { Text = "Проверить и установить MANIAC", AutoSize = true };
    private readonly Button logButton = new() { Text = "Проверить логи", AutoSize = true };
    private readonly Button launchButton = new() { Text = "Открыть TLauncher", AutoSize = true };
    private static readonly HttpClient Http = new() { Timeout = TimeSpan.FromSeconds(45) };

    public MainForm()
    {
        Text = "MANIAC Updater";
        Width = 740; Height = 570;
        StartPosition = FormStartPosition.CenterScreen;
        FormBorderStyle = FormBorderStyle.FixedDialog;
        MaximizeBox = false;

        var layout = new TableLayoutPanel { Dock = DockStyle.Fill, Padding = new Padding(16), ColumnCount = 1, RowCount = 8 };
        layout.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        Controls.Add(layout);
        layout.Controls.Add(new Label { Text = "Папка mods выбранной сборки TLauncher:", AutoSize = true });
        layout.Controls.Add(PathRow(modsBox, "Выбрать…", SelectMods));
        layout.Controls.Add(new Label { Text = "Папка игры (Game Directory) — для чтения логов:", AutoSize = true, Padding = new Padding(0, 10, 0, 0) });
        layout.Controls.Add(PathRow(gameBox, "Выбрать…", SelectGame));
        layout.Controls.Add(new Label { Text = "TLauncher.exe (необязательно):", AutoSize = true, Padding = new Padding(0, 10, 0, 0) });
        layout.Controls.Add(PathRow(launcherBox, "Выбрать…", SelectLauncher));
        var buttons = new FlowLayoutPanel { AutoSize = true, Dock = DockStyle.Fill };
        buttons.Controls.Add(updateButton); buttons.Controls.Add(logButton); buttons.Controls.Add(launchButton);
        layout.Controls.Add(buttons);
        var bottom = new FlowLayoutPanel { AutoSize = true, FlowDirection = FlowDirection.TopDown, Dock = DockStyle.Fill };
        bottom.Controls.Add(status); bottom.Controls.Add(output);
        layout.Controls.Add(bottom);

        updateButton.Click += async (_, _) => await UpdateMod();
        logButton.Click += (_, _) => CheckLogs();
        launchButton.Click += (_, _) => LaunchTLauncher();
        LoadSettings();
    }

    private Control PathRow(TextBox box, string buttonText, Action browse)
    {
        var row = new FlowLayoutPanel { AutoSize = true, WrapContents = false, Dock = DockStyle.Fill };
        box.ReadOnly = true;
        row.Controls.Add(box);
        var b = new Button { Text = buttonText, AutoSize = true };
        b.Click += (_, _) => browse();
        row.Controls.Add(b);
        return row;
    }

    private void SelectMods()
    {
        using var d = new FolderBrowserDialog { Description = "Выбери папку mods именно тестовой сборки MANIAC" };
        if (d.ShowDialog() == DialogResult.OK) { modsBox.Text = d.SelectedPath; SaveSettings(); }
    }
    private void SelectGame()
    {
        using var d = new FolderBrowserDialog { Description = "Выбери корневую папку тестовой игры (там должна быть папка logs)" };
        if (d.ShowDialog() == DialogResult.OK) { gameBox.Text = d.SelectedPath; SaveSettings(); }
    }
    private void SelectLauncher()
    {
        using var d = new OpenFileDialog { Filter = "TLauncher|TLauncher.exe|Программы|*.exe" };
        if (d.ShowDialog() == DialogResult.OK) { launcherBox.Text = d.FileName; SaveSettings(); }
    }

    private string SettingsPath => Path.Combine(AppContext.BaseDirectory, "settings.json");
    private void LoadSettings()
    {
        try
        {
            if (!File.Exists(SettingsPath)) return;
            var s = JsonSerializer.Deserialize<Settings>(File.ReadAllText(SettingsPath));
            if (s is null) return;
            modsBox.Text = s.ModsDirectory ?? "";
            gameBox.Text = s.GameDirectory ?? "";
            launcherBox.Text = s.LauncherPath ?? "";
        }
        catch { }
    }
    private void SaveSettings()
    {
        try { File.WriteAllText(SettingsPath, JsonSerializer.Serialize(new Settings(modsBox.Text, gameBox.Text, launcherBox.Text), new JsonSerializerOptions { WriteIndented = true })); }
        catch (Exception ex) { Write("Не удалось сохранить настройки: " + ex.Message); }
    }

    private async Task UpdateMod()
    {
        if (!Directory.Exists(modsBox.Text))
        {
            MessageBox.Show("Сначала выбери папку mods тестовой сборки TLauncher.", "Не выбрана папка");
            return;
        }
        updateButton.Enabled = false;
        try
        {
            status.Text = "Получаю манифест GitHub…";
            var manifest = await Http.GetFromJsonAsync<Manifest>(ManifestUrl) ?? throw new Exception("Пустой manifest.json");
            if (string.IsNullOrWhiteSpace(manifest.Version) || string.IsNullOrWhiteSpace(manifest.JarUrl) ||
                string.IsNullOrWhiteSpace(manifest.Sha256) || string.IsNullOrWhiteSpace(manifest.FileName))
                throw new Exception("В manifest.json не заполнены version, jarUrl, sha256 или fileName.");
            if (!Uri.TryCreate(manifest.JarUrl, UriKind.Absolute, out var uri) || uri.Scheme != Uri.UriSchemeHttps)
                throw new Exception("Ссылка на JAR должна быть HTTPS.");

            var target = Path.GetFullPath(Path.Combine(modsBox.Text, manifest.FileName));
            if (!target.StartsWith(Path.GetFullPath(modsBox.Text) + Path.DirectorySeparatorChar, StringComparison.OrdinalIgnoreCase))
                throw new Exception("Недопустимое имя файла в манифесте.");
            var temp = target + ".download";
            status.Text = $"Скачиваю MANIAC {manifest.Version}…";
            await using (var input = await Http.GetStreamAsync(uri))
            await using (var file = File.Create(temp))
                await input.CopyToAsync(file);

            await using (var stream = File.OpenRead(temp))
            {
                var hash = Convert.ToHexString(await SHA256.HashDataAsync(stream)).ToLowerInvariant();
                if (!CryptographicOperations.FixedTimeEquals(Convert.FromHexString(hash), Convert.FromHexString(manifest.Sha256.Trim().ToLowerInvariant())))
                    throw new Exception("SHA-256 не совпал. Файл не установлен; текущая версия сохранена.");
            }

            var current = Directory.GetFiles(modsBox.Text, "*.jar");
            var backupDir = Path.Combine(modsBox.Text, "maniac-backups");
            Directory.CreateDirectory(backupDir);
            foreach (var old in current.Where(f => Path.GetFileName(f).Contains("maniac", StringComparison.OrdinalIgnoreCase) ||
                                                  Path.GetFileName(f).Contains("maniaclives", StringComparison.OrdinalIgnoreCase)))
            {
                var backup = Path.Combine(backupDir, Path.GetFileNameWithoutExtension(old) + "-" + DateTime.Now.ToString("yyyyMMdd-HHmmss") + Path.GetExtension(old));
                File.Copy(old, backup, true);
                if (!string.Equals(old, target, StringComparison.OrdinalIgnoreCase)) File.Delete(old);
            }
            File.Move(temp, target, true);
            status.Text = $"Установлена версия {manifest.Version}.";
            Write($"Успешно установлена MANIAC {manifest.Version}. Резервные копии: {backupDir}");
        }
        catch (Exception ex)
        {
            status.Text = "Обновление не выполнено.";
            Write("ОШИБКА: " + ex.Message);
            MessageBox.Show(ex.Message, "Ошибка обновления", MessageBoxButtons.OK, MessageBoxIcon.Error);
        }
        finally { updateButton.Enabled = true; }
    }

    private void CheckLogs()
    {
        var log = Path.Combine(gameBox.Text, "logs", "latest.log");
        if (!File.Exists(log)) { Write("Не найден latest.log. Укажи правильную папку игры и сначала запусти тестовую сборку."); return; }
        try
        {
            var lines = File.ReadAllLines(log);
            var hits = lines.Where(l => l.Contains("[ERROR]", StringComparison.OrdinalIgnoreCase) ||
                                        l.Contains("[FATAL]", StringComparison.OrdinalIgnoreCase) ||
                                        l.Contains("Exception", StringComparison.OrdinalIgnoreCase)).ToArray();
            Write($"Проверен {log}. Строк: {lines.Length}. Подозрительных строк: {hits.Length}.");
            foreach (var line in hits.Take(40)) Write(line);
            if (hits.Length == 0) Write("Явных ERROR/FATAL/Exception в latest.log не найдено. Это не гарантирует отсутствие игровых ошибок.");
        }
        catch (Exception ex) { Write("Не удалось прочитать лог: " + ex.Message); }
    }

    private void LaunchTLauncher()
    {
        if (!File.Exists(launcherBox.Text)) { MessageBox.Show("Укажи путь к TLauncher.exe."); return; }
        try { Process.Start(new ProcessStartInfo(launcherBox.Text) { UseShellExecute = true }); Write("TLauncher открыт. Выбери профиль MANIAC TEST и запусти его."); }
        catch (Exception ex) { Write("Не удалось открыть TLauncher: " + ex.Message); }
    }

    private void Write(string text) => output.AppendText($"[{DateTime.Now:HH:mm:ss}] {text}{Environment.NewLine}");
    private sealed record Settings(string? ModsDirectory, string? GameDirectory, string? LauncherPath);
    private sealed class Manifest
    {
        public string Version { get; set; } = "";
        public string JarUrl { get; set; } = "";
        public string Sha256 { get; set; } = "";
        public string FileName { get; set; } = "MANIAC.jar";
    }
}