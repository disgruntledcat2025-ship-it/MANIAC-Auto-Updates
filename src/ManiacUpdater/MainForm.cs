using System.Diagnostics;
using System.Net.Http.Json;
using System.Security.Cryptography;
using System.Text.Json;

namespace ManiacUpdater;

public sealed partial class MainForm : Form
{
    private const string ManifestUrl = "https://raw.githubusercontent.com/disgruntledcat2025-ship-it/MANIAC-Auto-Updates/main/manifest.json";
    private readonly TextBox modsBox = new();
    private readonly TextBox gameBox = new();
    private readonly TextBox launcherBox = new();
    private readonly Label status = new() { Text = "Готово к работе." };
    private readonly TextBox output = new() { Multiline = true, ReadOnly = true, ScrollBars = ScrollBars.Vertical };
    private readonly InterfaceButton updateButton = new("Обновить MANIAC и Lives", ButtonTone.Primary);
    private readonly InterfaceButton logButton = new("Проверить лог", ButtonTone.Secondary);
    private readonly InterfaceButton launchButton = new("Открыть лаунчер", ButtonTone.Secondary);
    private readonly InterfaceButton checkAppUpdateButton = new("Проверить версию", ButtonTone.Secondary);
    private readonly InterfaceButton installAppUpdateButton = new("Обновить программу", ButtonTone.Outline) { Enabled = false };
    private readonly InterfaceButton startPostUpdateTestButton = new("Начать проверку", ButtonTone.Outline) { Visible = false };
    private readonly Label appUpdateStatus = new() { Text = $"MANIAC Updater {AppUpdater.CurrentVersion.ToString(3)}" };
    private AppUpdate? availableAppUpdate;
    private bool modOperationRunning;
    private bool appInstallRunning;
    private bool appCheckRunning;
    private static readonly HttpClient Http = new() { Timeout = TimeSpan.FromSeconds(45) };

    public MainForm()
    {
        BuildInterface();
        updateButton.Click += async (_, _) => await UpdateMod();
        logButton.Click += (_, _) => CheckLogs();
        launchButton.Click += (_, _) => LaunchTLauncher();
        checkAppUpdateButton.Click += async (_, _) => await CheckAppUpdates(showErrors: true);
        installAppUpdateButton.Click += async (_, _) => await InstallAppUpdate();
        startPostUpdateTestButton.Click += (_, _) => RunPostUpdateTest();
        LoadSettings();
        Write(string.IsNullOrWhiteSpace(modsBox.Text)
            ? "Выберите папку mods нужного профиля Minecraft."
            : "Профиль загружен.");

        Shown += async (_, _) =>
        {
            if (Directory.Exists(modsBox.Text))
                await UpdateMod(showErrors: false);
        };
    }

    protected override void OnFormClosing(FormClosingEventArgs e)
    {
        base.OnFormClosing(e);
        if (modOperationRunning && e.CloseReason == CloseReason.UserClosing)
        {
            e.Cancel = true;
            Write("Дождитесь завершения операции с модами.");
        }
    }

    private void RefreshOperationButtons()
    {
        var free = !modOperationRunning && !appInstallRunning;
        updateButton.Enabled = free;
        packButton.Enabled = free;
        checkAppUpdateButton.Enabled = !appCheckRunning && !appInstallRunning;
        installAppUpdateButton.Enabled = free && !appCheckRunning && availableAppUpdate is not null;
    }

    private async Task InstallGitHubPack()
    {
        if (modOperationRunning || appInstallRunning) return;

        modOperationRunning = true;
        RefreshOperationButtons();
        try
        {
            status.Text = "Проверяю сборку на GitHub…";
            var release = await GitHubModPack.CheckAsync();
            if (release is null)
            {
                status.Text = "Сборка ещё не опубликована на GitHub.";
                Write(status.Text);
                return;
            }

            var root = GitHubModPack.RequireModsDirectory(modsBox.Text);
            status.Text = $"Скачиваю сборку {release.Name} {release.Version}…";
            using var pack = await GitHubModPack.DownloadAsync(release);
            using var dialog = new ModPackDialog(root, pack);
            if (dialog.ShowDialog(this) != DialogResult.OK)
            {
                status.Text = "Установка сборки отменена.";
                return;
            }

            var selected = dialog.SelectedMods;
            status.Text = $"Устанавливаю сборку · выбрано {selected.Count}…";
            Write($"Установка сборки {pack.Title} в {root}");

            var result = await Task.Run(() => pack.Install(root, selected, SettingsDirectory));
            foreach (var name in result.Installed) Write($"Установлен мод: {name}.");
            foreach (var name in result.Skipped) Write($"Пропущен совпадающий мод или файл: {name}.");
            status.Text = $"Добавлено: {result.Installed.Count}   ·   Пропущено: {result.Skipped.Count}";
        }
        catch (Exception ex)
        {
            status.Text = "Не удалось установить сборку.";
            Write("Установка сборки: " + ex.Message);
            MessageBox.Show(this, ex.Message, "Сборка модов", MessageBoxButtons.OK, MessageBoxIcon.Warning);
        }
        finally
        {
            modOperationRunning = false;
            RefreshOperationButtons();
        }
    }

    private async Task CheckAppUpdates(bool showErrors)
    {
        if (appCheckRunning || appInstallRunning) return;
        appCheckRunning = true;
        RefreshOperationButtons();
        try
        {
            appUpdateStatus.Text = $"MANIAC Updater v{AppUpdater.CurrentVersion.ToString(3)}";
            availableAppUpdate = await AppUpdater.CheckForUpdateAsync();
            if (availableAppUpdate is null)
            {
                appUpdateStatus.Text = "Установлена актуальная версия программы.";
                if (showErrors) Write("Новых версий MANIAC Updater не найдено. Если релизы ещё не публиковались, это нормально.");
            }
            else
            {
                appUpdateStatus.Text = $"Доступна версия {availableAppUpdate.Version}.";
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
            appCheckRunning = false;
            RefreshOperationButtons();
        }
    }

    private async Task InstallAppUpdate()
    {
        if (modOperationRunning || appInstallRunning || appCheckRunning || availableAppUpdate is null) return;
        appInstallRunning = true;
        RefreshOperationButtons();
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
            appInstallRunning = false;
            RefreshOperationButtons();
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
        using var d = new FolderBrowserDialog { Description = "Выбери папку mods нужной установки Minecraft (обычно .minecraft\\mods)" };
        if (d.ShowDialog(this) == DialogResult.OK)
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
        using var d = new FolderBrowserDialog { Description = "Выбери корневую папку Minecraft (там находятся mods и logs)" };
        if (d.ShowDialog(this) == DialogResult.OK) { gameBox.Text = d.SelectedPath; SaveSettings(); }
    }
    private void SelectLauncher()
    {
        using var d = new OpenFileDialog { Filter = "Программы (*.exe)|*.exe|Все файлы (*.*)|*.*" };
        if (d.ShowDialog(this) == DialogResult.OK) { launcherBox.Text = d.FileName; SaveSettings(); }
    }

    private string SettingsDirectory =>
        Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "MANIAC Updater");

    private string SettingsPath => Path.Combine(SettingsDirectory, "settings.json");

    private static string StandardMinecraftDirectory =>
        Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData),
            ".minecraft");

    private static string StandardMinecraftModsDirectory =>
        Path.Combine(StandardMinecraftDirectory, "mods");

    // The user's isolated Steam/Forge test instance created for MANIAC.
    private static string ManiacTestDirectory =>
        Path.Combine("C:\\", "MANIAC_TEST", "Minecraft");

    private static bool IsSamePath(string? left, string right)
    {
        if (string.IsNullOrWhiteSpace(left)) return false;
        try
        {
            return string.Equals(
                Path.TrimEndingDirectorySeparator(Path.GetFullPath(left)),
                Path.TrimEndingDirectorySeparator(Path.GetFullPath(right)),
                StringComparison.OrdinalIgnoreCase);
        }
        catch { return false; }
    }

    private static bool TryGetManiacTestProfile(out string gameDirectory, out string modsDirectory)
    {
        gameDirectory = ManiacTestDirectory;
        modsDirectory = Path.Combine(gameDirectory, "mods");
        return Directory.Exists(gameDirectory)
            && Directory.Exists(Path.Combine(gameDirectory, "versions", "Forge 1.20.1"))
            && Directory.Exists(modsDirectory);
    }

    private void LoadSettings()
    {
        try
        {
            var standardGame = StandardMinecraftDirectory;
            if (File.Exists(SettingsPath))
            {
                var s = JsonSerializer.Deserialize<Settings>(File.ReadAllText(SettingsPath));
                if (s is not null)
                {
                    modsBox.Text = s.ModsDirectory ?? "";
                    gameBox.Text = s.GameDirectory ?? "";
                    launcherBox.Text = s.LauncherPath ?? "";

                    // The previous updater could already have overwritten the saved
                    // MANIAC_TEST path with the standard .minecraft path. Restore the
                    // known isolated Forge profile when it is actually present.
                    if (TryGetManiacTestProfile(out var testGame, out var testMods)
                        && (string.IsNullOrWhiteSpace(modsBox.Text)
                            || IsSamePath(modsBox.Text, StandardMinecraftModsDirectory)))
                    {
                        modsBox.Text = testMods;
                        gameBox.Text = testGame;
                        SaveSettings();
                        Write("Найден отдельный профиль Forge 1.20.1. Целевая папка обновления: " + testMods);
                    }
                    else if (string.IsNullOrWhiteSpace(modsBox.Text) && Directory.Exists(standardGame))
                    {
                        if (!string.IsNullOrWhiteSpace(gameBox.Text) && Directory.Exists(gameBox.Text))
                        {
                            modsBox.Text = Path.Combine(gameBox.Text, "mods");
                        }
                        else
                        {
                            gameBox.Text = standardGame;
                            modsBox.Text = StandardMinecraftModsDirectory;
                        }
                        SaveSettings();
                    }

                    NormalizeGameDirectoryFromMods();
                    if (!string.IsNullOrWhiteSpace(modsBox.Text))
                        Write("Папка mods выбранного профиля: " + modsBox.Text);
                    else
                        Write("Папка mods не выбрана. Выбери папку нужного профиля Minecraft.");
                    return;
                }
            }

            // Prefer the user's known isolated Forge test profile when it is present.
            if (TryGetManiacTestProfile(out var defaultTestGame, out var defaultTestMods))
            {
                gameBox.Text = defaultTestGame;
                modsBox.Text = defaultTestMods;
                SaveSettings();
                Write("Найден отдельный профиль Forge 1.20.1. Целевая папка обновления: " + defaultTestMods);
            }
            else if (Directory.Exists(standardGame))
            {
                gameBox.Text = standardGame;
                modsBox.Text = StandardMinecraftModsDirectory;
                Write("Найдена стандартная папка Minecraft: " + standardGame);
            }
        }
        catch (Exception ex)
        {
            Write("Не удалось прочитать настройки: " + ex.Message);
        }
    }

    private void SaveSettings()
    {
        try
        {
            Directory.CreateDirectory(SettingsDirectory);
            File.WriteAllText(
                SettingsPath,
                JsonSerializer.Serialize(
                    new Settings(modsBox.Text, gameBox.Text, launcherBox.Text),
                    new JsonSerializerOptions { WriteIndented = true }));
        }
        catch (Exception ex) { Write("Не удалось сохранить настройки: " + ex.Message); }
    }

    private static bool IsInside(string candidate, string parent)
    {
        var fullCandidate = Path.GetFullPath(candidate).TrimEnd(Path.DirectorySeparatorChar, Path.AltDirectorySeparatorChar);
        var fullParent = Path.GetFullPath(parent).TrimEnd(Path.DirectorySeparatorChar, Path.AltDirectorySeparatorChar);
        return fullCandidate.Equals(fullParent, StringComparison.OrdinalIgnoreCase) ||
               fullCandidate.StartsWith(fullParent + Path.DirectorySeparatorChar, StringComparison.OrdinalIgnoreCase);
    }

    private static string ExpectedModId(string name) =>
        name.Trim().ToUpperInvariant() switch
        {
            "MANIAC" => "maniacgamemod",
            "MANIAC LIVES" => "maniaclives",
            _ => throw new InvalidOperationException(
                $"Мод «{name}» не входит в разрешённый список. Updater изменяет только MANIAC и Maniac Lives.")
        };

    private static string? FindExistingManagedJar(string modsRoot, string modId)
    {
        var matches = Directory.EnumerateFiles(modsRoot, "*.jar", SearchOption.TopDirectoryOnly)
            .Where(path => ForgeModArchive.ReadIds(path).Contains(modId))
            .ToArray();

        if (matches.Length > 1)
            throw new InvalidOperationException(
                $"В папке mods найдено несколько JAR-файлов мода {modId}. Ничего не менял, чтобы случайно не удалить или не заменить не ту версию.");

        return matches.SingleOrDefault();
    }

    private async Task UpdateMod(bool showErrors = true)
    {
        if (modOperationRunning || appInstallRunning) return;

        var plans = new List<ModInstallPlan>();
        var installed = new List<ModInstallPlan>();
        var temporaryFiles = new List<string>();
        var temporaryDirectory = Path.Combine(Path.GetTempPath(), "MANIAC-ModUpdate-" + Guid.NewGuid().ToString("N"));

        if (string.IsNullOrWhiteSpace(modsBox.Text) || !Directory.Exists(modsBox.Text))
        {
            MessageBox.Show(
                "Папка mods не найдена. Запусти Minecraft Forge один раз или выбери папку mods вручную.",
                "Не выбрана папка mods");
            return;
        }

        modOperationRunning = true;
        RefreshOperationButtons();
        try
        {
            var modsRoot = GitHubModPack.RequireModsDirectory(modsBox.Text);
            Write("Проверяю и устанавливаю моды в: " + modsRoot);
            using var operationLock = GitHubModPack.LockDirectory(modsRoot, SettingsDirectory);
            status.Text = "Проверяю обновления MANIAC и Maniac Lives…";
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
                    FileName = ReadString(root, "fileName", "maniacgamemod.jar")
                });

            if (entries.Count == 0)
                throw new InvalidOperationException("manifest.json не содержит разрешённых модов.");
            if (entries.Count > 2)
                throw new InvalidOperationException("В манифесте может быть не больше двух модов: MANIAC и Maniac Lives.");

            var seenModIds = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
            var uniqueTargets = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
            Directory.CreateDirectory(temporaryDirectory);

            foreach (var mod in entries)
            {
                ValidateModEntry(mod);
                var modId = ExpectedModId(mod.Name);
                if (!seenModIds.Add(modId))
                    throw new InvalidOperationException($"Мод {mod.Name} указан в манифесте больше одного раза.");

                var existingTarget = FindExistingManagedJar(modsRoot, modId);
                var target = existingTarget ?? Path.GetFullPath(Path.Combine(modsRoot, mod.FileName));
                if (!IsInside(target, modsRoot) ||
                    !string.Equals(Path.GetDirectoryName(target), modsRoot, StringComparison.OrdinalIgnoreCase))
                    throw new InvalidOperationException($"Недопустимый путь файла для мода {mod.Name}.");
                if (!uniqueTargets.Add(target))
                    throw new InvalidOperationException($"Повторяется целевой файл: {Path.GetFileName(target)}.");

                if (File.Exists(target))
                {
                    var existingIds = ForgeModArchive.ReadIds(target);
                    if (!existingIds.Contains(modId))
                        throw new InvalidOperationException(
                            $"Файл {Path.GetFileName(target)} уже существует, но внутри нет modId={modId}. Я не буду его перезаписывать.");
                    await using var installedStream = File.OpenRead(target);
                    var installedHash = Convert.ToHexString(await SHA256.HashDataAsync(installedStream)).ToLowerInvariant();
                    if (string.Equals(installedHash, mod.Sha256, StringComparison.OrdinalIgnoreCase))
                    {
                        Write($"{mod.Name} {mod.Version} уже установлен в {target}; SHA-256 совпадает, пропускаю.");
                        continue;
                    }
                }

                var temp = Path.Combine(temporaryDirectory, mod.FileName + ".download");
                temporaryFiles.Add(temp);
                status.Text = $"Скачиваю {mod.Name} {mod.Version}…";
                await using (var input = await Http.GetStreamAsync(mod.JarUrl))
                await using (var file = File.Create(temp))
                    await input.CopyToAsync(file);

                await using (var stream = File.OpenRead(temp))
                {
                    var actualHash = Convert.ToHexString(await SHA256.HashDataAsync(stream)).ToLowerInvariant();
                    if (!CryptographicOperations.FixedTimeEquals(
                        Convert.FromHexString(actualHash), Convert.FromHexString(mod.Sha256)))
                        throw new InvalidOperationException($"SHA-256 для {mod.Name} не совпал. Ни один мод не заменён.");
                }

                if (!ForgeModArchive.ReadIds(temp).Contains(modId))
                    throw new InvalidOperationException(
                        $"Скачанный файл не содержит ожидаемый Forge modId={modId}. Ничего не устанавливал.");

                plans.Add(new ModInstallPlan(mod, target, temp));
            }

            if (plans.Count == 0)
            {
                status.Text = "Моды из манифеста уже актуальны.";
                Write("Все моды из манифеста уже установлены. Папка mods не изменялась.");
                return;
            }

            var backupRoot = Path.Combine(
                Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                "MANIAC Updater",
                "backups",
                DateTime.Now.ToString("yyyyMMdd-HHmmss-fff"));
            Directory.CreateDirectory(backupRoot);

            // Keep backups outside .minecraft/mods so that the mods directory receives
            // only the intended MANIAC / Maniac Lives JAR replacements.
            foreach (var plan in plans)
            {
                if (!File.Exists(plan.Target)) continue;
                plan.Backup = Path.Combine(backupRoot, Path.GetFileName(plan.Target));
                File.Copy(plan.Target, plan.Backup, false);
            }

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
                Write($"Установлен {plan.Mod.Name} {plan.Mod.Version} в {plan.Target}. Резервная копия: {(plan.Backup ?? "не требовалась")}.");
            Write("Готово. Проверены SHA-256 и Forge modId. Остальные моды и файлы Minecraft не менялись.");
        }
        catch (Exception ex)
        {
            status.Text = "Обновление не выполнено.";
            Write("ОШИБКА: " + ex.Message);
            if (showErrors) MessageBox.Show(this, ex.Message, "Ошибка обновления", MessageBoxButtons.OK, MessageBoxIcon.Error);
        }
        finally
        {
            foreach (var temp in temporaryFiles)
            {
                try { if (File.Exists(temp)) File.Delete(temp); } catch { }
            }
            try { if (Directory.Exists(temporaryDirectory)) Directory.Delete(temporaryDirectory, true); } catch { }
            modOperationRunning = false;
            RefreshOperationButtons();
        }
    }

    private static void ValidateModEntry(ModManifest mod)
    {
        var modId = ExpectedModId(mod.Name);
        var canonicalFileName = modId switch
        {
            "maniacgamemod" => "maniacgamemod.jar",
            "maniaclives" => "maniaclives.jar",
            _ => throw new InvalidOperationException("Неизвестный разрешённый modId.")
        };

        if (string.IsNullOrWhiteSpace(mod.Version) ||
            string.IsNullOrWhiteSpace(mod.JarUrl) ||
            string.IsNullOrWhiteSpace(mod.Sha256) ||
            string.IsNullOrWhiteSpace(mod.FileName))
            throw new InvalidOperationException("В записи мода должны быть заполнены version, jarUrl, sha256 и fileName.");

        if (!Uri.TryCreate(mod.JarUrl, UriKind.Absolute, out var uri) ||
            uri.Scheme != Uri.UriSchemeHttps ||
            !string.Equals(uri.Host, "github.com", StringComparison.OrdinalIgnoreCase) ||
            !uri.AbsolutePath.StartsWith(
                "/disgruntledcat2025-ship-it/MANIAC-Auto-Updates/releases/download/",
                StringComparison.OrdinalIgnoreCase))
            throw new InvalidOperationException($"Ссылка для {mod.Name} должна вести на официальный GitHub Releases репозитория MANIAC.");

        if (mod.Sha256.Length != 64 || !mod.Sha256.All(Uri.IsHexDigit))
            throw new InvalidOperationException($"SHA-256 для {mod.Name} должен содержать 64 шестнадцатеричных символа.");

        var expectedPrefix = modId + "-";
        var permittedFileName =
            string.Equals(mod.FileName, canonicalFileName, StringComparison.OrdinalIgnoreCase) ||
            mod.FileName.StartsWith(expectedPrefix, StringComparison.OrdinalIgnoreCase);
        if (!permittedFileName ||
            !string.Equals(Path.GetFileName(mod.FileName), mod.FileName, StringComparison.Ordinal) ||
            !mod.FileName.EndsWith(".jar", StringComparison.OrdinalIgnoreCase))
            throw new InvalidOperationException(
                $"Для {mod.Name} разрешён только файл {canonicalFileName} или его версионное имя.");
    }

    private void CheckLogs()
    {
        if (string.IsNullOrWhiteSpace(modsBox.Text) || !Directory.Exists(modsBox.Text))
        {
            Write("Сначала выбери существующую папку mods Minecraft.");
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
            Write("Запустите выбранный профиль Minecraft и снова нажмите «Проверить лог». Папка игры должна содержать mods и logs.");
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
            Write($"Проверен лог игры: {log}. Строк: {lines.Length}. Подозрительных строк: {hits.Length}.");
            foreach (var line in hits.Take(40)) Write(line);
            if (hits.Length == 0) Write("Явных ERROR/FATAL/Exception в latest.log не найдено. Это не гарантирует отсутствие игровых ошибок.");
        }
        catch (Exception ex) { Write("Не удалось прочитать лог: " + ex.Message); }
    }

    private void LaunchTLauncher()
    {
        if (!File.Exists(launcherBox.Text)) { MessageBox.Show("Укажите путь к исполняемому файлу лаунчера."); return; }
        try { Process.Start(new ProcessStartInfo(launcherBox.Text) { UseShellExecute = true }); Write("Лаунчер открыт."); }
        catch (Exception ex) { Write("Не удалось открыть лаунчер: " + ex.Message); }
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