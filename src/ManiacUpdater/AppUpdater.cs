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
        // The repository also publishes MANIAC mod releases. The newest release may
        // therefore be a JAR-only release; scan releases and select the newest one
        // that actually contains both updater assets.
        using var response = await Http.GetAsync(LatestReleaseUrl.Replace("/releases/latest", "/releases?per_page=100"));
        if (response.StatusCode == System.Net.HttpStatusCode.NotFound)
            return null;
        response.EnsureSuccessStatusCode();

        using var json = JsonDocument.Parse(await response.Content.ReadAsStringAsync());
        string? exe = null;
        string? checksum = null;
        Version? latest = null;
        foreach (var release in json.RootElement.EnumerateArray())
        {
            string? candidateExe = null;
            string? candidateChecksum = null;
            foreach (var asset in release.GetProperty("assets").EnumerateArray())
            {
                var name = asset.GetProperty("name").GetString();
                var url = asset.GetProperty("browser_download_url").GetString();
                if (string.Equals(name, "MANIAC-Updater.exe", StringComparison.OrdinalIgnoreCase)) candidateExe = url;
                if (string.Equals(name, "MANIAC-Updater.exe.sha256", StringComparison.OrdinalIgnoreCase)) candidateChecksum = url;
            }

            var tag = release.GetProperty("tag_name").GetString()?.TrimStart('v', 'V');
            if (candidateExe is not null && candidateChecksum is not null &&
                Version.TryParse(tag, out var candidateVersion) &&
                (latest is null || candidateVersion > latest))
            {
                latest = candidateVersion;
                exe = candidateExe;
                checksum = candidateChecksum;
            }
        }

        if (latest is null || latest <= CurrentVersion)
            return null;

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

        var logPath = Path.Combine(updateDir, "update.log");
        var readyPath = Path.Combine(updateDir, "helper.ready");
        var installDirectory = Path.GetDirectoryName(fullTarget)!;
        var stagedPath = Path.Combine(installDirectory, $".maniac-update-{Guid.NewGuid():N}.exe");
        Process? helperProcess = null;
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
            var markerPath = Path.Combine(updateDir, "self-test.result");
            var script = $@"
$ErrorActionPreference = 'Stop'
$target = '{EscapePowerShell(fullTarget)}'
$workingDirectory = '{EscapePowerShell(installDirectory)}'
$source = '{EscapePowerShell(downloadedExe)}'
$waitPid = {Environment.ProcessId}
$log = '{EscapePowerShell(logPath)}'
$marker = '{EscapePowerShell(markerPath)}'
$staged = '{EscapePowerShell(stagedPath)}'
$ready = '{EscapePowerShell(readyPath)}'
$backup = $target + '.previous.' + [guid]::NewGuid().ToString('N')
$app = $null
function Write-UpdateLog([string]$message) {{
    try {{ Add-Content -LiteralPath $log -Value ('[' + (Get-Date -Format 'yyyy-MM-dd HH:mm:ss') + '] ' + $message) }} catch {{}}
}}
try {{
    Set-Content -LiteralPath $log -Value ('[' + (Get-Date -Format 'yyyy-MM-dd HH:mm:ss') + '] Helper started; preparing replacement.')
    Copy-Item -LiteralPath $source -Destination $staged -Force
    if ((Get-Item -LiteralPath $staged).Length -lt 1000000) {{ throw 'Staged EXE is unexpectedly small.' }}
    Set-Content -LiteralPath $ready -Value 'READY'
    while (Get-Process -Id $waitPid -ErrorAction SilentlyContinue) {{ Start-Sleep -Milliseconds 250 }}
    Write-UpdateLog 'Original process exited.'
    if (Test-Path -LiteralPath $target) {{
        Move-Item -LiteralPath $target -Destination $backup
        Write-UpdateLog ('Previous version backed up to ' + $backup)
    }}
    Move-Item -LiteralPath $staged -Destination $target
    Write-UpdateLog 'New executable installed.'
    if (Test-Path -LiteralPath $marker) {{ Remove-Item -LiteralPath $marker -Force }}
    $argumentLine = '--post-update-test {update.Version} ""' + $marker + '""'
    $app = Start-Process -FilePath $target -ArgumentList $argumentLine -WorkingDirectory $workingDirectory -PassThru
    Write-UpdateLog ('Started updated process. PID=' + $app.Id)
    $openDeadline = (Get-Date).AddSeconds(90)
    while (!(Test-Path -LiteralPath $marker) -and (Get-Date) -lt $openDeadline) {{
        if ($app.HasExited) {{ throw ('Updated app exited before opening. Exit code: ' + $app.ExitCode) }}
        Start-Sleep -Milliseconds 250
    }}
    if (!(Test-Path -LiteralPath $marker)) {{ throw 'Updated app did not signal that its window opened within 90 seconds.' }}
    $state = (Get-Content -LiteralPath $marker -Raw).Trim()
    if ($state -ne 'OPENED' -and $state -ne 'OK') {{ throw ('Unexpected startup marker: ' + $state) }}
    Write-UpdateLog 'Updated app window opened. Waiting for self-test.'
    $testDeadline = (Get-Date).AddSeconds(90)
    while ((Get-Date) -lt $testDeadline) {{
        if (Test-Path -LiteralPath $marker) {{
            $state = (Get-Content -LiteralPath $marker -Raw).Trim()
            if ($state -eq 'OK') {{
                Write-UpdateLog 'SUCCESS: self-test passed. Removing backup.'
                if (Test-Path -LiteralPath $backup) {{ Remove-Item -LiteralPath $backup -Force }}
                exit 0
            }}
            if ($state.StartsWith('FAIL')) {{ throw $state }}
        }}
        if ($app.HasExited) {{ throw ('Updated app exited before test completed. Exit code: ' + $app.ExitCode) }}
        Start-Sleep -Milliseconds 500
    }}
    throw 'The startup check did not complete within 90 seconds.'
}} catch {{
    Write-UpdateLog ('FAIL: ' + $_.Exception.ToString())
    if ($app -and !$app.HasExited) {{ Stop-Process -Id $app.Id -Force -ErrorAction SilentlyContinue }}
    if (Test-Path -LiteralPath $backup) {{
        if (Test-Path -LiteralPath $target) {{ Remove-Item -LiteralPath $target -Force }}
        Move-Item -LiteralPath $backup -Destination $target
        Write-UpdateLog 'Previous version restored; restarting it.'
        Start-Process -FilePath $target -WorkingDirectory $workingDirectory
    }} elseif ((Test-Path -LiteralPath $ready) -and (Test-Path -LiteralPath $target)) {{
        Write-UpdateLog 'Replacement failed before backup; restarting the original executable.'
        Start-Process -FilePath $target -WorkingDirectory $workingDirectory
    }}
    exit 1
}} finally {{
    if (Test-Path -LiteralPath $staged) {{ Remove-Item -LiteralPath $staged -Force -ErrorAction SilentlyContinue }}
}}
";
            await File.WriteAllTextAsync(scriptPath, script, new UTF8Encoding(encoderShouldEmitUTF8Identifier: true));

            var powershell = Path.Combine(Environment.SystemDirectory, "WindowsPowerShell", "v1.0", "powershell.exe");
            var start = new ProcessStartInfo(powershell)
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
            helperProcess = Process.Start(start)
                ?? throw new InvalidOperationException("Не удалось запустить помощник установки обновления.");

            var readiness = Stopwatch.StartNew();
            while (!File.Exists(readyPath))
            {
                if (helperProcess.HasExited || readiness.Elapsed > TimeSpan.FromSeconds(45))
                    throw new InvalidOperationException($"Помощник обновления не подготовил замену EXE. Журнал: {logPath}");
                await Task.Delay(100);
            }
        }
        catch
        {
            if (helperProcess is not null)
            {
                try { if (!helperProcess.HasExited) { helperProcess.Kill(); await helperProcess.WaitForExitAsync(); } }
                catch (InvalidOperationException) { }
                finally
                {
                    try { File.Delete(stagedPath); } catch (IOException) { } catch (UnauthorizedAccessException) { }
                }
            }
            else
            {
                try { Directory.Delete(updateDir, true); } catch (IOException) { } catch (UnauthorizedAccessException) { }
            }
            throw;
        }
        finally
        {
            helperProcess?.Dispose();
        }
    }

    private static string EscapePowerShell(string value) => value.Replace("'", "''");
}
