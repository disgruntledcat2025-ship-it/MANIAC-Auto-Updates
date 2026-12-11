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
    private readonly Button updateButton = new() { Text = "Обновить MANIAC + Maniac Lives", AutoSize = true };
    private readonly Button logButton = new() { Text = "Проверить логи", AutoSize = true };
    private readonly Button launchButton = new() { Text = "Открыть TLauncher", AutoSize = true };
    private readonly Button checkAppUpdateButton = new() { Text = "Проверить обновления программы", AutoSize = true };
    private readonly Button installAppUpdateButton = new() { Text = "Обновить программу", AutoSize = true, Enabled = false };
    private readonly Button startPostUpdateTestButton = new() { Text = "Начать проверку", AutoSize = true, Visible = false };
    private readonly Label appUpdateStatus = new() { AutoSize = true, Text = "Проверка обновлений программы…" };
    private AppUpdate? availableAppUpdate;
    private static readonly HttpClient Http = new() { Timeout = TimeSpan.FromSeconds(45) };

    public MainForm()
    {
        Text = "MANIAC Updater";
        Width = 740; Height = 570;
        StartPosition = FormStartPosition.CenterScreen;
        FormBorderStyle = FormBorderStyle.FixedDialog;
        MaximizeBox = false;

        var layout = new TableLayoutPanel { Dock = DockStyle.Fill, Padding = new Padding(16), ColumnCount = 1, RowCount = 9 };
        Controls.Add(layout);
        layout.Controls.Add(new Label { Text = "Папка mods выбранной тестовой сборки TLauncher:", AutoSize = true });
        layout.Controls.Add(PathRow(modsBox, "Выбрать…", SelectMods));
        layout.Controls.Add(new Label { Text = "Папка игры (Game Directory) — для чтения логов:", AutoSize = true, Padding = new Padding(0, 10, 0, 0) });
        layout.Controls.Add(PathRow(gameBox, "Выбрать…", SelectGame));
        layout.Controls.Add(new Label { Text = "TLauncher.exe (необязательно):", AutoSize = true, Padding = new Padding(0, 10, 0, 0) });
        layout.Controls.Add(PathRow(launcherBox, "Выбрать…", SelectLauncher));
        var buttons = new FlowLayoutPanel { AutoSize = true, Dock = DockStyle.Fill };
        buttons.Controls.Add(updateButton); buttons.Controls.Add(logButton); buttons.Controls.Add(launchButton);
        layout.Controls.Add(buttons);
        var appUpdates = new FlowLayoutPanel { AutoSize = true, Dock = DockStyle.Fill, WrapContents = true };
        appUpdates.Controls.Add(appUpdateStatus);
        appUpdates.Controls.Add(checkAppUpdateButton);
        appUpdates.Controls.Add(installAppUpdateButton);
        appUpdates.Controls.Add(startPostUpdateTestButton);
        layout.Controls.Add(appUpdates);
        var bottom = new FlowLayoutPanel { AutoSize = true, FlowDirection = FlowDirection.TopDown, Dock = DockStyle.Fill };
        bottom.Controls.Add(status); bottom.Controls.Add(output);
        layout.Controls.Add(bottom);

        updateButton.Click += async (_, _) => await UpdateMod();
        logButton.Click += (_, _) => CheckLogs();
        launchButton.Click += (_, _) => LaunchTLauncher();
        checkAppUpdateButton.Click += async (_, _) => await CheckAppUpdates(showErrors: true);
        installAppUpdateButton.Click += async (_, _) => await InstallAppUpdate();
        startPostUpdateTestButton.Click += (_, _) => RunPostUpdateTest();
        LoadSettings();
        Shown += async (_, _) =>
        {
            await CheckAppUpdates(showErrors: false);
            // Install a verified updater release automatically, then let the restarted app continue.
            if (availableAppUpdate is not null)
            {
                Write($"Автоматически устанавливаю MANIAC Updater {availableAppUpdate.Version}…");
                await InstallAppUpdate();
                return;
            }

            // If a MANIAC TEST mods folder was saved, check/install the published mod update automatically.
            // UpdateMod validates the dedicated folder, HTTPS URL and SHA-256, and backs up the exact target JAR.
            if (Directory.Exists(modsBox.Text))
            {
                Write("Автоматическая проверка MANIAC для сохранённого тестового профиля…");
                await UpdateMod();
            }
        };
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

    private async Task CheckAppUpdates(bool showErrors)
    {
        checkAppUpdateButton.Enabled = false;
        try
        {
            appUpdateStatus.Text = $"MANIAC Updater v{AppUpdater.CurrentVersion.ToString(3)}";
            availableAppUpdate = await AppUpdater.CheckForUpdateAsync();
            if (availableAppUpdate is null)
            {
                appUpdateStatus.Text = "Установлена актуальная версия программы.";
                installAppUpdateButton.Enabled = false;
                if (showErrors) Write("Новых версий MANIAC Updater не найдено. Если релизы ещё не публиковались, это нормально.");
            }
            else
            {
                appUpdateStatus.Text = $"Доступна версия {availableAppUpdate.Version}.";
                installAppUpdateButton.Enabled = true;
                Write($"Доступно обновление самой программы: {availableAppUpdate.Version}. Нажми «Обновить программу».");
            }
        }
        catch (Exception ex)
        {
            appUpdateStatus.Text = "Не удалось проверить обновления программы.";
            if (showErrors) Write("Проверка обновлений MANIAC Updater: " + ex.Message);
        }
        finally
        {
            checkAppUpdateButton.Enabled = true;
        }
    }

    private async Task InstallAppUpdate()
    {
        if (availableAppUpdate is null)
        {
            await CheckAppUpdates(showErrors: true);
            if (availableAppUpdate is null) return;
        }

        checkAppUpdateButton.Enabled = false;
        installAppUpdateButton.Enabled = false;
        updateButton.Enabled = false;
        try
        {
            appUpdateStatus.Text = $"Скачиваю MANIAC Updater {availableAppUpdate.Version}…";
            await AppUpdater.InstallUpdateAsync(availableAppUpdate);
            appUpdateStatus.Text = "Проверка SHA-256 пройдена. Перезапускаю программу…";
            Write("Обновление программы загружено и проверено по SHA-256. Сейчас MANIAC Updater перезапустится и выполнит самопроверку.");
            Application.Exit();
        }
        catch (Exception ex)
        {
            appUpdateStatus.Text = "Обновление программы не выполнено.";
            Write("Не удалось обновить MANIAC Updater: " + ex.Message);
            MessageBox.Show(ex.Message, "Ошибка обновления программы", MessageBoxButtons.OK, MessageBoxIcon.Error);
            checkAppUpdateButton.Enabled = true;
            installAppUpdateButton.Enabled = true;
            updateButton.Enabled = true;
        }
    }

    private string? postUpdateVersion;
    private string? postUpdateMarkerPath;

    public void ConfigurePostUpdate(string version, string? markerPath)
    {
        postUpdateVersion = version;
        postUpdateMarkerPath = markerPath;
        appUpdateStatus.Text = $"Обновление до {version} установлено. Нажми «Начать проверку».";
        startPostUpdateTestButton.Visible = true;
        startPostUpdateTestButton.Enabled = true;
        installAppUpdateButton.Enabled = false;
        Write($"MANIAC Updater {version} запущен после обновления. Нажми «Начать проверку», чтобы проверить новую версию.");
    }

    internal void RunPostUpdateTest()
    {
        startPostUpdateTestButton.Enabled = false;
        try
        {
            Program.RunPostUpdateSelfTest(postUpdateVersion);
            if (!string.IsNullOrWhiteSpace(postUpdateMarkerPath))
                File.WriteAllText(postUpdateMarkerPath, "OK");
            appUpdateStatus.Text = $"Версия {postUpdateVersion}: проверка успешно пройдена.";
            Write("Проверка завершена успешно. Новая версия работает корректно.");
            startPostUpdateTestButton.Text = "Проверка пройдена";
        }
        catch (Exception ex)
        {
            if (!string.IsNullOrWhiteSpace(postUpdateMarkerPath))
            {
                try { File.WriteAllText(postUpdateMarkerPath, "FAIL: " + ex); } catch { }
            }
            appUpdateStatus.Text = "Проверка не пройдена. Выполняется восстановление старой версии…";
            Write("Самопроверка не пройдена: " + ex.Message);
            MessageBox.Show(ex.Message, "Проверка обновления", MessageBoxButtons.OK, MessageBoxIcon.Error);
            Application.Exit();
        }
    }

    private void SelectMods()
    {
        using var d = new FolderBrowserDialog { Description = "Выбери папку mods именно тестовой сборки MANIAC" };
        if (d.ShowDialog() == DialogResult.OK)
        {
            modsBox.Text = d.SelectedPath;
            NormalizeGameDirectoryFromMods(force: true);
            SaveSettings();
        }
    }

    private void NormalizeGameDirectoryFromMods(bool force = false)
    {
        if (string.IsNullOrWhiteSpace(modsBox.Text)) return;
        try
        {
            var fullMods = Path.GetFullPath(modsBox.Text);
            if (!string.Equals(Path.GetFileName(fullMods.TrimEnd(Path.DirectorySeparatorChar)), "mods", StringComparison.OrdinalIgnoreCase)) return;
            var detectedGame = Directory.GetParent(fullMods)?.FullName;
            if (string.IsNullOrWhiteSpace(detectedGame)) return;
            var current = string.IsNullOrWhiteSpace(gameBox.Text) ? "" : Path.GetFullPath(gameBox.Text);
            var detected = Path.GetFullPath(detectedGame);
            if (force || !Directory.Exists(Path.Combine(current, "logs")) ||
                !string.Equals(Path.Combine(current, "mods"), fullMods, StringComparison.OrdinalIgnoreCase))
                gameBox.Text = detected;
        }
        catch { }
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
            NormalizeGameDirectoryFromMods();
        }
        catch { }
    }
    private void SaveSettings()
    {
        try { File.WriteAllText(SettingsPath, JsonSerializer.Serialize(new Settings(modsBox.Text, gameBox.Text, launcherBox.Text), new JsonSerializerOptions { WriteIndented = true })); }
        catch (Exception ex) { Write("Не удалось сохранить настройки: " + ex.Message); }
    }

    private static bool IsInside(string candidate, string parent)
    {
        var fullCandidate = Path.GetFullPath(candidate).TrimEnd(Path.DirectorySeparatorChar, Path.AltDirectorySeparatorChar);
        var fullParent = Path.GetFullPath(parent).TrimEnd(Path.DirectorySeparatorChar, Path.AltDirectorySeparatorChar);
        return fullCandidate.Equals(fullParent, StringComparison.OrdinalIgnoreCase) ||
               fullCandidate.StartsWith(fullParent + Path.DirectorySeparatorChar, StringComparison.OrdinalIgnoreCase);
    }

    private void EnsureNotNormalMinecraft(string path, string description)
    {
        var normal = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), ".minecraft");
        if (IsInside(path, normal))
            throw new InvalidOperationException($"{description} указывает на обычную папку .minecraft. Выбери отдельную папку профиля MANIAC TEST — обычная игра защищена от изменений.");
    }

    private async Task UpdateMod()
    {
        var plans = new List<ModInstallPlan>();
        var installed = new List<ModInstallPlan>();
        var temporaryFiles = new List<string>();
        if (!Directory.Exists(modsBox.Text))
        {
            MessageBox.Show("Сначала выбери папку mods тестовой сборки TLauncher.", "Не выбрана папка");
            return;
        }

        updateButton.Enabled = false;
        try
        {
            EnsureNotNormalMinecraft(modsBox.Text, "Папка mods");
            status.Text = "Получаю список модов из GitHub…";
            // Bypass intermediary caches so the updater never validates an older manifest.
            using var request = new HttpRequestMessage(HttpMethod.Get,
                ManifestUrl + "?cache=" + DateTimeOffset.UtcNow.ToUnixTimeSeconds());
            request.Headers.CacheControl = new System.Net.Http.Headers.CacheControlHeaderValue
            {
                NoCache = true,
                NoStore = true
            };
            using var response = await Http.SendAsync(request);
            response.EnsureSuccessStatusCode();
            var manifestJson = await response.Content.ReadAsStringAsync();
            using var manifestDocument = JsonDocument.Parse(manifestJson.TrimStart('\uFEFF'));
            var root = manifestDocument.RootElement;

            // Parse property names explicitly (case-insensitive) and accept both the
            // current mods[] format and the legacy single-mod root format.
            static string ReadString(JsonElement element, string name, string fallback = "")
            {
                foreach (var property in element.EnumerateObject())
                    if (string.Equals(property.Name, name, StringComparison.OrdinalIgnoreCase))
                        return property.Value.ValueKind == JsonValueKind.String
                            ? property.Value.GetString() ?? fallback
                            : fallback;
                return fallback;
            }

            var entries = new List<ModManifest>();
            JsonElement modsElement = default;
            var hasMods = false;
            foreach (var property in root.EnumerateObject())
                if (string.Equals(property.Name, "mods", StringComparison.OrdinalIgnoreCase))
                {
                    modsElement = property.Value;
                    hasMods = true;
                    break;
                }

            if (hasMods && modsElement.ValueKind == JsonValueKind.Array)
            {
                foreach (var item in modsElement.EnumerateArray())
                    entries.Add(new ModManifest
                    {
                        Name = ReadString(item, "name"),
                        Version = ReadString(item, "version"),
                        JarUrl = ReadString(item, "jarUrl"),
                        Sha256 = ReadString(item, "sha256"),
                        FileName = ReadString(item, "fileName")
                    });
            }

            if (entries.Count == 0)
                entries.Add(new ModManifest
                {
                    Name = "MANIAC",
                    Version = ReadString(root, "version"),
                    JarUrl = ReadString(root, "jarUrl"),
                    Sha256 = ReadString(root, "sha256"),
                    FileName = ReadString(root, "fileName", "MANIAC.jar")
                });

            if (entries.Count == 0)
                throw new Exception("manifest.json прочитан, но в нём нет ни одной записи мода.");
            if (entries.Count is < 1 or > 10)
                throw new Exception("В списке должно быть от 1 до 10 модов.");

            var modsRoot = Path.GetFullPath(modsBox.Text);
            var uniqueTargets = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
            foreach (var mod in entries)
            {
                ValidateModEntry(mod);
                var target = Path.GetFullPath(Path.Combine(modsRoot, mod.FileName));
                if (!IsInside(target, modsRoot) ||
                    !string.Equals(Path.GetDirectoryName(target), modsRoot, StringComparison.OrdinalIgnoreCase))
                    throw new Exception($"Недопустимый путь файла для мода {mod.Name}.");
                if (!uniqueTargets.Add(target))
                    throw new Exception($"В манифесте повторяется имя файла: {mod.FileName}.");

                if (File.Exists(target))
                {
                    await using var installedStream = File.OpenRead(target);
                    var installedHash = Convert.ToHexString(await SHA256.HashDataAsync(installedStream)).ToLowerInvariant();
                    if (string.Equals(installedHash, mod.Sha256, StringComparison.OrdinalIgnoreCase))
                    {
                        Write($"{mod.Name} {mod.Version} уже установлен; пропускаю.");
                        continue;
                    }
                }

                var temp = target + ".download";
                temporaryFiles.Add(temp);
                if (File.Exists(temp)) File.Delete(temp);
                status.Text = $"Скачиваю {mod.Name} {mod.Version}…";
                await using (var input = await Http.GetStreamAsync(mod.JarUrl))
                await using (var file = File.Create(temp))
                    await input.CopyToAsync(file);

                await using (var stream = File.OpenRead(temp))
                {
                    var actualHash = Convert.ToHexString(await SHA256.HashDataAsync(stream)).ToLowerInvariant();
                    if (!CryptographicOperations.FixedTimeEquals(
                        Convert.FromHexString(actualHash), Convert.FromHexString(mod.Sha256)))
                    {
                        File.Delete(temp);
                        throw new Exception($"SHA-256 для {mod.Name} не совпал. Ни один мод ещё не заменён.");
                    }
                }
                plans.Add(new ModInstallPlan(mod, target, temp));
            }

            if (plans.Count == 0)
            {
                status.Text = "Оба мода уже актуальны.";
                Write("Все моды из манифеста уже установлены. Никаких файлов не менял.");
                return;
            }

            var backupDir = Path.Combine(modsRoot, "maniac-backups");
            Directory.CreateDirectory(backupDir);

            // Back up every old file before replacing either mod.
            foreach (var plan in plans)
            {
                if (!File.Exists(plan.Target)) continue;
                plan.Backup = Path.Combine(backupDir,
                    Path.GetFileNameWithoutExtension(plan.Target) + "-" +
                    DateTime.Now.ToString("yyyyMMdd-HHmmss-fff") + Path.GetExtension(plan.Target));
                File.Copy(plan.Target, plan.Backup, false);
            }

            // Install only after all downloads and hashes have passed. If one replacement
            // fails, restore every file already replaced in this update batch.
            try
            {
                foreach (var plan in plans)
                {
                    File.Move(plan.Temp, plan.Target, true);
                    plan.Installed = true;
                    installed.Add(plan);
                }
            }
            catch
            {
                foreach (var plan in installed.AsEnumerable().Reverse())
                {
                    if (plan.Backup is not null && File.Exists(plan.Backup))
                        File.Copy(plan.Backup, plan.Target, true);
                    else if (File.Exists(plan.Target))
                        File.Delete(plan.Target);
                }
                throw;
            }

            status.Text = $"Обновлено модов: {installed.Count}.";
            foreach (var plan in installed)
                Write($"Установлен {plan.Mod.Name} {plan.Mod.Version}. Резервная копия: {(plan.Backup ?? "не требовалась")}.");
            Write("Пакетное обновление завершено: все файлы проверены по SHA-256 до начала замены.");
        }
        catch (Exception ex)
        {
            status.Text = "Обновление не выполнено.";
            Write("ОШИБКА: " + ex.Message);
            MessageBox.Show(ex.Message, "Ошибка обновления", MessageBoxButtons.OK, MessageBoxIcon.Error);
        }
        finally
        {
            foreach (var temp in temporaryFiles)
            {
                try { if (File.Exists(temp)) File.Delete(temp); } catch { }
            }
            updateButton.Enabled = true;
        }
    }

    private static void ValidateModEntry(ModManifest mod)
    {
        if (string.IsNullOrWhiteSpace(mod.Name) || string.IsNullOrWhiteSpace(mod.Version) ||
            string.IsNullOrWhiteSpace(mod.JarUrl) || string.IsNullOrWhiteSpace(mod.Sha256) ||
            string.IsNullOrWhiteSpace(mod.FileName))
            throw new Exception("В записи мода должны быть заполнены name, version, jarUrl, sha256 и fileName.");
        if (!Uri.TryCreate(mod.JarUrl, UriKind.Absolute, out var uri) || uri.Scheme != Uri.UriSchemeHttps)
            throw new Exception($"Ссылка для {mod.Name} должна использовать HTTPS.");
        if (mod.Sha256.Length != 64 || !mod.Sha256.All(Uri.IsHexDigit))
            throw new Exception($"SHA-256 для {mod.Name} должен содержать 64 шестнадцатеричных символа.");
        if (!string.Equals(Path.GetFileName(mod.FileName), mod.FileName, StringComparison.Ordinal) ||
            !mod.FileName.EndsWith(".jar", StringComparison.OrdinalIgnoreCase))
            throw new Exception($"Для {mod.Name} указано недопустимое имя JAR-файла.");
    }

    private void CheckLogs()
    {
        try
        {
            EnsureNotNormalMinecraft(modsBox.Text, "Папка mods");
            EnsureNotNormalMinecraft(gameBox.Text, "Папка игры");
        }
        catch (Exception ex) { Write(ex.Message); return; }

        if (string.IsNullOrWhiteSpace(modsBox.Text) || !Directory.Exists(modsBox.Text))
        {
            Write("Сначала выбери существующую папку mods тестовой сборки.");
            return;
        }

        string? resolvedGame = null;
        var candidates = new List<string>();
        if (!string.IsNullOrWhiteSpace(gameBox.Text)) candidates.Add(Path.GetFullPath(gameBox.Text));
        try
        {
            var modsFull = Path.GetFullPath(modsBox.Text);
            if (string.Equals(Path.GetFileName(modsFull.TrimEnd(Path.DirectorySeparatorChar)), "mods", StringComparison.OrdinalIgnoreCase))
            {
                var parent = Directory.GetParent(modsFull)?.FullName;
                if (!string.IsNullOrWhiteSpace(parent) && !candidates.Contains(parent, StringComparer.OrdinalIgnoreCase))
                    candidates.Add(parent);
            }
        }
        catch { }

        foreach (var candidate in candidates)
        {
            if (File.Exists(Path.Combine(candidate, "logs", "latest.log")))
            {
                resolvedGame = candidate;
                break;
            }
        }

        if (resolvedGame is null)
        {
            Write("latest.log пока не найден. Проверены пути:");
            foreach (var candidate in candidates) Write("  " + Path.Combine(candidate, "logs", "latest.log"));
            Write("Запусти именно профиль MANIAC TEST в TLauncher, дождись главного меню игры и нажми «Проверить логи» ещё раз. Папка игры должна быть родительской для выбранной папки mods.");
            return;
        }

        gameBox.Text = resolvedGame;
        SaveSettings();
        var log = Path.Combine(resolvedGame, "logs", "latest.log");
        try
        {
            var lines = File.ReadAllLines(log);
            var hits = lines.Where(l => l.Contains("[ERROR]", StringComparison.OrdinalIgnoreCase) ||
                                        l.Contains("[FATAL]", StringComparison.OrdinalIgnoreCase) ||
                                        l.Contains("Exception", StringComparison.OrdinalIgnoreCase)).ToArray();
            Write($"Проверен лог тестовой игры: {log}. Строк: {lines.Length}. Подозрительных строк: {hits.Length}.");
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
        public List<ModManifest>? Mods { get; set; }
    }
    private sealed class ModManifest
    {
        public string Name { get; set; } = "";
        public string Version { get; set; } = "";
        public string JarUrl { get; set; } = "";
        public string Sha256 { get; set; } = "";
        public string FileName { get; set; } = "";
    }
    private sealed class ModInstallPlan(ModManifest mod, string target, string temp)
    {
        public ModManifest Mod { get; } = mod;
        public string Target { get; } = target;
        public string Temp { get; } = temp;
        public string? Backup { get; set; }
        public bool Installed { get; set; }
    }
}