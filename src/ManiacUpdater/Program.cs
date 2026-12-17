using System.Diagnostics;

namespace ManiacUpdater;

internal static class Program
{
    [STAThread]
    static void Main(string[] args)
    {
        ApplicationConfiguration.Initialize();

        var postUpdateIndex = Array.FindIndex(args, a =>
            string.Equals(a?.Trim('"'), "--post-update-test", StringComparison.OrdinalIgnoreCase));

        if (postUpdateIndex >= 0)
        {
            var expectedVersion = postUpdateIndex + 1 < args.Length
                ? args[postUpdateIndex + 1]?.Trim().Trim('"')
                : null;
            var markerPath = ResolvePostUpdateMarkerPath(args, postUpdateIndex);

            try
            {
                var form = new MainForm();
                var confirmedVersion = Version.TryParse(expectedVersion, out var parsedExpected)
                    ? parsedExpected.ToString(3)
                    : AppUpdater.CurrentVersion.ToString(3);
                form.ConfigurePostUpdate(confirmedVersion);
                form.Shown += async (_, _) =>
                {
                    try
                    {
                        if (markerPath is null)
                            throw new InvalidOperationException("Не найден файл состояния обновления.");

                        WriteMarker(markerPath, "OPENED");
                        RunPostUpdateSelfTest(confirmedVersion);

                        // v1.0.15 rejects OK if it hasn't read OPENED yet.
                        // Its helper acknowledges OPENED in the update log.
                        await WaitForLegacyStartupAcknowledgementAsync(markerPath);
                        WriteMarker(markerPath, "OK");
                        form.ShowPostUpdateResult(confirmedVersion);
                    }
                    catch (Exception ex)
                    {
                        TryWriteMarker(markerPath, "FAIL: " + ex);
                        MessageBox.Show(
                            "Не удалось завершить проверку обновления:\n" + ex.Message,
                            "Проверка обновления",
                            MessageBoxButtons.OK,
                            MessageBoxIcon.Error);
                        Application.Exit();
                    }
                };
                Application.Run(form);
            }
            catch (Exception ex)
            {
                TryWriteMarker(markerPath, "FAIL: " + ex);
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

    private static string? ResolvePostUpdateMarkerPath(string[] args, int postUpdateIndex)
    {
        // Older updater builds construct the final PowerShell argument with doubled
        // quotes. Normalize those quotes before using the path.
        if (postUpdateIndex + 2 < args.Length)
        {
            var candidate = args[postUpdateIndex + 2]?.Trim().Trim('"');
            if (!string.IsNullOrWhiteSpace(candidate))
            {
                try
                {
                    candidate = Path.GetFullPath(candidate);
                    var parent = Path.GetDirectoryName(candidate);
                    if (!string.IsNullOrWhiteSpace(parent) &&
                        Directory.Exists(parent) &&
                        string.Equals(Path.GetFileName(candidate), "self-test.result", StringComparison.OrdinalIgnoreCase))
                        return candidate;
                }
                catch { }
            }
        }

        // Compatibility fallback: the old updater creates this marker in a uniquely
        // named folder under %TEMP% before launching the replacement executable.
        try
        {
            return Directory.EnumerateDirectories(Path.GetTempPath(), "MANIAC-Updater-*")
                .OrderByDescending(Directory.GetCreationTimeUtc)
                .Select(directory => Path.Combine(directory, "self-test.result"))
                .FirstOrDefault();
        }
        catch
        {
            return null;
        }
    }

    private static async Task WaitForLegacyStartupAcknowledgementAsync(string markerPath)
    {
        var updateDir = Path.GetDirectoryName(markerPath)!;
        if (File.Exists(Path.Combine(updateDir, "helper.ready")))
            return;

        var logPath = Path.Combine(updateDir, "update.log");
        var timer = Stopwatch.StartNew();
        while (timer.Elapsed < TimeSpan.FromSeconds(15))
        {
            try
            {
                if (File.ReadAllText(logPath).Contains("Updated app window opened.", StringComparison.Ordinal))
                    return;
            }
            catch (IOException) { }
            await Task.Delay(150);
        }
    }

    private static void WriteMarker(string markerPath, string value)
    {
        var staging = markerPath + ".writing";
        File.WriteAllText(staging, value);
        File.Move(staging, markerPath, overwrite: true);
    }

    private static void TryWriteMarker(string? markerPath, string value)
    {
        if (string.IsNullOrWhiteSpace(markerPath)) return;
        try { WriteMarker(markerPath, value); } catch { }
    }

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
    }
}
