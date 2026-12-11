using System.Reflection;
using System.Text.Json;

namespace ManiacUpdater;

internal static class Program
{
    [STAThread]
    static void Main(string[] args)
    {
        ApplicationConfiguration.Initialize();

        var postUpdateIndex = Array.FindIndex(args, a => string.Equals(a, "--post-update-test", StringComparison.OrdinalIgnoreCase));
        if (postUpdateIndex >= 0)
        {
            var version = postUpdateIndex + 1 < args.Length ? args[postUpdateIndex + 1] : null;
            var markerPath = postUpdateIndex + 2 < args.Length ? args[postUpdateIndex + 2] : null;
            try
            {
                var form = new MainForm();
                form.ConfigurePostUpdate(AppUpdater.CurrentVersion.ToString(3), markerPath);
                form.Shown += (_, _) =>
                {
                    if (!string.IsNullOrWhiteSpace(markerPath))
                        File.WriteAllText(markerPath, "OPENED");
                };
                Application.Run(form);
            }
            catch (Exception ex)
            {
                if (!string.IsNullOrWhiteSpace(markerPath))
                {
                    try { File.WriteAllText(markerPath, "FAIL: " + ex); } catch { }
                }
                MessageBox.Show(
                    "Обновлённая программа не смогла запуститься:\n" + ex.Message,
                    "Ошибка запуска обновления",
                    MessageBoxButtons.OK,
                    MessageBoxIcon.Error);
            }
            return;
        }

        Application.Run(new MainForm());
    }

    // 1.0.8 keeps the same guarded self-update path while adding batch mod installation.
    internal static void RunPostUpdateSelfTest(string? expectedVersion)
    {
        var exePath = Environment.ProcessPath;
        if (string.IsNullOrWhiteSpace(exePath) || !File.Exists(exePath))
            throw new InvalidOperationException("Исполняемый файл программы не найден.");

        var file = new FileInfo(exePath);
        if (file.Length < 1_000_000)
            throw new InvalidOperationException("Размер EXE подозрительно мал.");

        var actualVersion = AppUpdater.CurrentVersion;
        if (!string.IsNullOrWhiteSpace(expectedVersion) &&
            Version.TryParse(expectedVersion, out var expected) &&
            (actualVersion.Major != expected.Major ||
             actualVersion.Minor != expected.Minor ||
             actualVersion.Build != expected.Build))
            throw new InvalidOperationException($"Ожидалась версия {expected}, запущена {actualVersion}.");

        var settingsPath = Path.Combine(AppContext.BaseDirectory, "settings.json");
        if (File.Exists(settingsPath))
        {
            using var _ = JsonDocument.Parse(File.ReadAllText(settingsPath));
        }

        var probe = Path.Combine(Path.GetTempPath(), "maniac-updater-selftest-" + Guid.NewGuid().ToString("N") + ".tmp");
        try
        {
            File.WriteAllText(probe, "MANIAC-UPDATER-SELF-TEST");
            if (File.ReadAllText(probe) != "MANIAC-UPDATER-SELF-TEST")
                throw new InvalidOperationException("Проверка чтения и записи временных файлов не прошла.");
        }
        finally
        {
            try { if (File.Exists(probe)) File.Delete(probe); } catch { }
        }

        using (var testForm = new MainForm()) { }
    }
}
