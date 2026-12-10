using System.Diagnostics;
using System.Net.Http.Headers;
using System.Reflection;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;

namespace ManiacUpdater;

internal sealed record AppUpdate(Version Version, string ExeUrl, string ChecksumUrl);

internal static class AppUpdater
{
    private const string LatestReleaseUrl = "https://api.github.com/repos/disgruntledcat2025-ship-it/MANIAC-Auto-Updates/releases/latest";
    private static readonly HttpClient Http = CreateHttpClient();

    private static HttpClient CreateHttpClient()
    {
        var client = new HttpClient { Timeout = TimeSpan.FromMinutes(3) };
        client.DefaultRequestHeaders.UserAgent.Add(new ProductInfoHeaderValue("MANIAC-Updater", CurrentVersion.ToString(3)));
        client.DefaultRequestHeaders.Accept.Add(new MediaTypeWithQualityHeaderValue("application/vnd.github+json"));
        return client;
    }

    public static Version CurrentVersion
    {
        get
        {
            var version = Assembly.GetExecutingAssembly().GetName().Version ?? new Version(1, 0, 0);
            return new Version(version.Major, Math.Max(0, version.Minor), Math.Max(0, version.Build));
        }
    }

    public static async Task<AppUpdate?> CheckForUpdateAsync()
    {
        using var response = await Http.GetAsync(LatestReleaseUrl);
        if (response.StatusCode == System.Net.HttpStatusCode.NotFound)
            return null; // No updater release has been published yet.
        response.EnsureSuccessStatusCode();

        using var json = JsonDocument.Parse(await response.Content.ReadAsStringAsync());
        var root = json.RootElement;
        var tag = root.GetProperty("tag_name").GetString()?.TrimStart('v', 'V');
        if (!Version.TryParse(tag, out var latest) || latest <= CurrentVersion)
            return null;

        string? exe = null;
        string? checksum = null;
        foreach (var asset in root.GetProperty("assets").EnumerateArray())
        {
            var name = asset.GetProperty("name").GetString();
            var url = asset.GetProperty("browser_download_url").GetString();
            if (string.Equals(name, "MANIAC-Updater.exe", StringComparison.OrdinalIgnoreCase)) exe = url;
            if (string.Equals(name, "MANIAC-Updater.exe.sha256", StringComparison.OrdinalIgnoreCase)) checksum = url;
        }

        if (string.IsNullOrWhiteSpace(exe) || string.IsNullOrWhiteSpace(checksum) ||
            !Uri.TryCreate(exe, UriKind.Absolute, out var exeUri) || exeUri.Scheme != Uri.UriSchemeHttps ||
            !Uri.TryCreate(checksum, UriKind.Absolute, out var checksumUri) || checksumUri.Scheme != Uri.UriSchemeHttps)
            throw new InvalidOperationException("В последнем релизе не найдены EXE и файл SHA-256.");

        return new AppUpdate(latest, exe, checksum);
    }

    public static async Task InstallUpdateAsync(AppUpdate update)
    {
        var target = Environment.ProcessPath;
        if (string.IsNullOrWhiteSpace(target) || !File.Exists(target))
            throw new InvalidOperationException("Не удалось определить путь запущенного MANIAC Updater.");

        var fullTarget = Path.GetFullPath(target);
        var tempRoot = Path.GetFullPath(Path.GetTempPath());
        if (fullTarget.StartsWith(tempRoot, StringComparison.OrdinalIgnoreCase) ||
            fullTarget.Contains("Rar$", StringComparison.OrdinalIgnoreCase))
            throw new InvalidOperationException("Программа запущена из временной папки архива. Сначала распакуй MANIAC-Updater.exe из ZIP в постоянную папку (например, Документы\\MANIAC Updater) и запускай его оттуда.");

        var updateDir = Path.Combine(Path.GetTempPath(), "MANIAC-Updater-" + Guid.NewGuid().ToString("N"));
        Directory.CreateDirectory(updateDir);
        var downloadedExe = Path.Combine(updateDir, "MANIAC-Updater.exe");
        var checksumPath = Path.Combine(updateDir, "MANIAC-Updater.exe.sha256");

        try
        {
            await using (var source = await Http.GetStreamAsync(update.ExeUrl))
            await using (var destination = File.Create(downloadedExe))
                await source.CopyToAsync(destination);

            await File.WriteAllTextAsync(checksumPath, await Http.GetStringAsync(update.ChecksumUrl), Encoding.UTF8);
            var checksumLine = (await File.ReadAllTextAsync(checksumPath)).Trim();
            var expectedHash = checksumLine.Split((char[]?)null, StringSplitOptions.RemoveEmptyEntries).FirstOrDefault();
            if (expectedHash is null || expectedHash.Length != 64 || !expectedHash.All(Uri.IsHexDigit))
                throw new InvalidOperationException("Файл контрольной суммы релиза имеет неверный формат.");

            await using (var stream = File.OpenRead(downloadedExe))
            {
                var actualHash = Convert.ToHexString(await SHA256.HashDataAsync(stream));
                if (!CryptographicOperations.FixedTimeEquals(
                    Convert.FromHexString(actualHash),
                    Convert.FromHexString(expectedHash)))
                    throw new InvalidOperationException("SHA-256 новой версии не совпал. Текущая программа оставлена без изменений.");
            }

            var scriptPath = Path.Combine(updateDir, "replace-and-test.ps1");
            var logPath = Path.Combine(updateDir, "update.log");
            var markerPath = Path.Combine(updateDir, "self-test.result");
            var script = $@"
$ErrorActionPreference = 'Stop'
$target = '{EscapePowerShell(target)}'
$source = '{EscapePowerShell(downloadedExe)}'
$waitPid = {Environment.ProcessId}
$log = '{EscapePowerShell(logPath)}'
$marker = '{EscapePowerShell(markerPath)}'
$staged = $target + '.new'
$backup = $target + '.previous'
Set-Content -LiteralPath $log -Value 'Updater helper started.'
try {{
    while (Get-Process -Id $waitPid -ErrorAction SilentlyContinue) {{ Start-Sleep -Milliseconds 250 }}
    Add-Content -LiteralPath $log -Value 'Original process exited; preparing replacement.'
    if (Test-Path -LiteralPath $backup) {{ Remove-Item -LiteralPath $backup -Force }}
    Copy-Item -LiteralPath $source -Destination $staged -Force
    if ((Get-Item -LiteralPath $staged).Length -lt 1000000) {{ throw 'Staged EXE is unexpectedly small.' }}
    if (Test-Path -LiteralPath $target) {{ Move-Item -LiteralPath $target -Destination $backup -Force }}
    Move-Item -LiteralPath $staged -Destination $target -Force
    Remove-Item -LiteralPath $source -Force
    Add-Content -LiteralPath $log -Value 'Replacement completed; launching updated app.'
    if (Test-Path -LiteralPath $marker) {{ Remove-Item -LiteralPath $marker -Force }}
    $app = Start-Process -FilePath $target -ArgumentList ('--post-update-test {update.Version} ""' + $marker + '""') -PassThru
    $openDeadline = (Get-Date).AddSeconds(60)
    while (!(Test-Path -LiteralPath $marker) -and (Get-Date) -lt $openDeadline) {{
        if ($app.HasExited) {{ throw ('Updated app exited before opening. Exit code: ' + $app.ExitCode) }}
        Start-Sleep -Milliseconds 250
    }}
    if (!(Test-Path -LiteralPath $marker)) {{ throw 'Updated app did not open its main window.' }}
    $state = (Get-Content -LiteralPath $marker -Raw).Trim()
    if ($state -ne 'OPENED') {{ throw ('Unexpected startup marker: ' + $state) }}
    Add-Content -LiteralPath $log -Value 'Updated app window opened. Waiting for user to press Start test.'
    $testDeadline = (Get-Date).AddMinutes(15)
    while ((Get-Date) -lt $testDeadline) {{
        if (Test-Path -LiteralPath $marker) {{
            $state = (Get-Content -LiteralPath $marker -Raw).Trim()
            if ($state -eq 'OK') {{
                Add-Content -LiteralPath $log -Value 'SUCCESS: user-started self-test passed.'
                if (Test-Path -LiteralPath $backup) {{ Remove-Item -LiteralPath $backup -Force }}
                exit 0
            }}
            if ($state.StartsWith('FAIL')) {{ throw $state }}
        }}
        if ($app.HasExited) {{ throw ('Updated app exited before test completed. Exit code: ' + $app.ExitCode) }}
        Start-Sleep -Milliseconds 500
    }}
    throw 'User did not complete the update test within 15 minutes.'
}} catch {{
    Add-Content -LiteralPath $log -Value ('FAIL: ' + $_.Exception.ToString())
    if ($app -and !$app.HasExited) {{ Stop-Process -Id $app.Id -Force -ErrorAction SilentlyContinue }}
    if (Test-Path -LiteralPath $backup) {{
        if (Test-Path -LiteralPath $target) {{ Remove-Item -LiteralPath $target -Force }}
        Move-Item -LiteralPath $backup -Destination $target -Force
        Add-Content -LiteralPath $log -Value 'Previous version restored; restarting it.'
        Start-Process -FilePath $target
    }}
}}
";
            await File.WriteAllTextAsync(scriptPath, script, new UTF8Encoding(false));

            var start = new ProcessStartInfo("powershell.exe")
            {
                UseShellExecute = false,
                CreateNoWindow = true,
                WindowStyle = ProcessWindowStyle.Hidden
            };
            start.ArgumentList.Add("-NoProfile");
            start.ArgumentList.Add("-ExecutionPolicy");
            start.ArgumentList.Add("Bypass");
            start.ArgumentList.Add("-File");
            start.ArgumentList.Add(scriptPath);
            var helperProcess = Process.Start(start);
            if (helperProcess is null)
                throw new InvalidOperationException("Не удалось запустить помощник установки обновления.");
        }
        catch
        {
            try { if (Directory.Exists(updateDir)) Directory.Delete(updateDir, true); } catch { }
            throw;
        }
    }

    private static string EscapePowerShell(string value) => value.Replace("'", "''");
}
