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
            try
            {
                RunPostUpdateSelfTest(postUpdateIndex + 1 < args.Length ? args[postUpdateIndex + 1] : null);
                if (postUpdateIndex + 2 < args.Length)
                    File.WriteAllText(args[postUpdateIndex + 2], "OK");
                var form = new MainForm();
                form.SetPostUpdateStatus(AppUpdater.CurrentVersion.ToString(3));
                MessageBox.Show(
                    $"MANIAC Updater {AppUpdater.CurrentVersion.ToString(3)} успешно обновлён.\nСамопроверка пройдена.",
                    "Обновление завершено",
                    MessageBoxButtons.OK,
                    MessageBoxIcon.Information);
                Application.Run(form);
            }
            catch (Exception ex)
            {
                MessageBox.Show(
                    "Новая версия запустилась, но самопроверка не пройдена:\n" + ex.Message,
                    "Проверка обновления",
                    MessageBoxButtons.OK,
                    MessageBoxIcon.Error);
            }
            return;
        }

        Application.Run(new MainForm());
    }

    private static void RunPostUpdateSelfTest(string? expectedVersion)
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

        // Build the main window once to ensure the updated WinForms UI can initialize.
        using (var testForm = new MainForm()) { }

    }
}
