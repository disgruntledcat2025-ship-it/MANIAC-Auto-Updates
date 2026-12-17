using System.IO.Compression;
using System.Net;
using System.Net.Http.Json;
using System.Security.Cryptography;

namespace ManiacUpdater;

internal sealed record PackRelease(string Name, string Version, string ZipUrl, string Sha256);

internal sealed record PackMod(string FileName, IReadOnlySet<string> ModIds)
{
    internal string Name => Path.GetFileNameWithoutExtension(FileName);
    public override string ToString() => Name;
}

internal sealed record PackInstallResult(IReadOnlyList<string> Installed, IReadOnlyList<string> Skipped);

internal sealed class GitHubModPack : IDisposable
{
    internal const string ReleasesUrl = "https://github.com/disgruntledcat2025-ship-it/MANIAC-Auto-Updates/releases";
    private const string ManifestUrl =
        "https://raw.githubusercontent.com/disgruntledcat2025-ship-it/MANIAC-Auto-Updates/main/modpack.json";
    private const string ReleasePath = "/disgruntledcat2025-ship-it/MANIAC-Auto-Updates/releases/download/";
    private static readonly HttpClient Http = new() { Timeout = TimeSpan.FromMinutes(3) };
    private static readonly HashSet<string> ManagedIds = new(StringComparer.OrdinalIgnoreCase)
    {
        "maniacgamemod", "maniaclives"
    };

    private readonly DirectoryInfo directory;
    private readonly Dictionary<PackMod, string> files;
    private readonly PackRelease release;

    private GitHubModPack(PackRelease release, DirectoryInfo directory, Dictionary<PackMod, string> files)
    {
        this.release = release;
        this.directory = directory;
        this.files = files;
    }

    internal string Title => $"{release.Name} {release.Version}";
    internal IReadOnlyList<PackMod> Mods => files.Keys.OrderBy(mod => mod.Name, StringComparer.CurrentCultureIgnoreCase).ToArray();

    internal static async Task<PackRelease?> CheckAsync(string? profile = null)
    {
        using var request = new HttpRequestMessage(HttpMethod.Get, ManifestUrl)
        {
            Headers = { CacheControl = new() { NoCache = true } }
        };
        using var response = await Http.SendAsync(request);
        if (response.StatusCode == HttpStatusCode.NotFound) return null;
        response.EnsureSuccessStatusCode();
        var catalog = await response.Content.ReadFromJsonAsync<PackCatalog>()
            ?? throw new InvalidDataException("Список сборок GitHub не удалось прочитать.");
        var pack = catalog.Pack;
        if (profile is not null)
            catalog.Profiles.TryGetValue(profile, out pack);
        if (pack is not null) ValidateRelease(pack);
        return pack;
    }

    internal static async Task<GitHubModPack> DownloadAsync(PackRelease release)
    {
        var url = ValidateRelease(release);
        var directory = Directory.CreateTempSubdirectory("MANIAC-Pack-");
        try
        {
            var archivePath = Path.Combine(directory.FullName, "pack.zip");
            using var timeout = new CancellationTokenSource(Http.Timeout);
            await using (var input = await Http.GetStreamAsync(url, timeout.Token))
            await using (var output = File.Create(archivePath))
                await input.CopyToAsync(output, timeout.Token);

            var files = await Task.Run(() => Unpack(release, archivePath, directory.FullName));
            return new GitHubModPack(release, directory, files);
        }
        catch
        {
            DeleteStaging(directory);
            throw;
        }
    }

    internal static string RequireModsDirectory(string path)
    {
        if (string.IsNullOrWhiteSpace(path) || !Directory.Exists(path))
            throw new InvalidOperationException("Выберите существующую папку mods нужного профиля Minecraft.");

        var root = Path.TrimEndingDirectorySeparator(Path.GetFullPath(path));
        if (!string.Equals(Path.GetFileName(root), "mods", StringComparison.OrdinalIgnoreCase))
            throw new InvalidOperationException("Выберите папку mods внутри профиля Minecraft.");
        return root;
    }

    internal static FileStream LockDirectory(string root, string settingsDirectory)
    {
        Directory.CreateDirectory(settingsDirectory);
        var key = Convert.ToHexString(SHA256.HashData(System.Text.Encoding.UTF8.GetBytes(root.ToUpperInvariant())));
        try
        {
            return new FileStream(Path.Combine(settingsDirectory, key + ".lock"),
                FileMode.OpenOrCreate, FileAccess.ReadWrite, FileShare.None);
        }
        catch (IOException ex)
        {
            throw new IOException("Эта папка mods уже используется или недоступна для обновления.", ex);
        }
    }

    internal static bool ContainsAllMods(string root, IReadOnlyDictionary<string, string[]> expectedMods)
    {
        var entries = Directory.EnumerateFileSystemEntries(root)
            .Select(path => Path.GetFileName(path))
            .ToHashSet(StringComparer.OrdinalIgnoreCase);
        var missingFiles = expectedMods.Where(mod => !entries.Contains(mod.Key)).ToArray();
        if (missingFiles.Length == 0) return true;

        var installedIds = Directory.EnumerateFiles(root, "*.jar")
            .SelectMany(ForgeModArchive.ReadIds)
            .ToHashSet(StringComparer.OrdinalIgnoreCase);
        return missingFiles.All(mod => mod.Value.Any(installedIds.Contains));
    }

    internal PackInstallResult InstallAll(string root)
    {
        var installed = new List<string>();
        var skipped = new List<string>();
        var staged = new List<(PackMod Mod, string Temporary, string Target)>();
        var committed = new List<string>();
        var existingIds = Directory.EnumerateFiles(root, "*.jar")
            .SelectMany(ForgeModArchive.ReadIds)
            .ToHashSet(StringComparer.OrdinalIgnoreCase);
        var staging = Directory.CreateDirectory(Path.Combine(root, ".maniac-" + Guid.NewGuid().ToString("N")));

        try
        {
            foreach (var (mod, source) in files)
            {
                var target = Path.Combine(root, mod.FileName);
                if (File.Exists(target) || Directory.Exists(target) || mod.ModIds.Any(existingIds.Contains))
                {
                    skipped.Add(mod.Name);
                    continue;
                }

                var temporary = Path.Combine(staging.FullName, staged.Count + ".tmp");
                File.Copy(source, temporary);
                existingIds.UnionWith(mod.ModIds);
                staged.Add((mod, temporary, target));
            }

            foreach (var (mod, temporary, target) in staged)
            {
                File.Move(temporary, target, overwrite: false);
                committed.Add(target);
                installed.Add(mod.Name);
            }
            return new PackInstallResult(installed, skipped);
        }
        catch (Exception ex)
        {
            var rollbackErrors = new List<Exception>();
            foreach (var target in committed)
            {
                try { File.Delete(target); }
                catch (Exception rollbackError) when (rollbackError is IOException or UnauthorizedAccessException)
                {
                    rollbackErrors.Add(rollbackError);
                }
            }

            if (rollbackErrors.Count != 0)
                throw new IOException(
                    "Установка прервалась, и некоторые добавленные файлы остались в папке mods. " +
                    "Подробности: " + string.Join(" / ", rollbackErrors.Select(error => error.Message)), ex);
            throw;
        }
        finally
        {
            DeleteStaging(staging);
        }
    }

    public void Dispose() => DeleteStaging(directory);

    internal static Uri ValidateRelease(PackRelease release)
    {
        if (string.IsNullOrWhiteSpace(release.Name) || string.IsNullOrWhiteSpace(release.Version))
            throw new InvalidDataException("В modpack.json должны быть заполнены name и version.");

        if (!Uri.TryCreate(release.ZipUrl, UriKind.Absolute, out var url) ||
            url.Scheme != Uri.UriSchemeHttps || !url.IsDefaultPort || url.UserInfo.Length != 0 ||
            !string.Equals(url.Host, "github.com", StringComparison.OrdinalIgnoreCase) ||
            !url.AbsolutePath.StartsWith(ReleasePath, StringComparison.OrdinalIgnoreCase) ||
            !url.AbsolutePath.EndsWith(".zip", StringComparison.OrdinalIgnoreCase) ||
            url.AbsolutePath[ReleasePath.Length..].Split('/').Length != 2)
            throw new InvalidDataException("ZIP сборки должен находиться в релизе официального репозитория MANIAC.");

        if (release.Sha256?.Length != 64 || !release.Sha256.All(Uri.IsHexDigit))
            throw new InvalidDataException("В modpack.json требуется SHA-256 архива в шестнадцатеричном виде.");

        return url;
    }

    internal static Dictionary<PackMod, string> Unpack(PackRelease release, string archivePath, string destination)
    {
        using (var input = File.OpenRead(archivePath))
        {
            var hash = SHA256.HashData(input);
            if (!CryptographicOperations.FixedTimeEquals(hash, Convert.FromHexString(release.Sha256)))
                throw new InvalidDataException("SHA-256 архива сборки не совпал.");
        }

        using var archive = ZipFile.OpenRead(archivePath);
        var files = new Dictionary<PackMod, string>();
        var names = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        var modIds = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        foreach (var entry in archive.Entries)
        {
            var relativePath = entry.FullName.Replace('\\', '/');
            var fileName = relativePath.StartsWith("mods/", StringComparison.OrdinalIgnoreCase)
                ? relativePath["mods/".Length..] : relativePath;
            if (!fileName.EndsWith(".jar", StringComparison.OrdinalIgnoreCase)) continue;

            if (fileName.IndexOfAny(['/', '\\', ':', '<', '>', '|', '?', '*', '"']) >= 0 ||
                fileName.Any(char.IsControl) || !names.Add(fileName))
                throw new InvalidDataException($"Неверное или повторяющееся имя JAR: {relativePath}.");

            var stagedPath = Path.Combine(destination, files.Count + ".jar.tmp");
            entry.ExtractToFile(stagedPath);
            var ids = ForgeModArchive.ReadIds(stagedPath);
            if (ids.Count == 0)
                throw new InvalidDataException($"В файле {fileName} не найдены метаданные мода Forge.");
            if (ids.Overlaps(ManagedIds))
                throw new InvalidDataException($"{fileName} обновляется отдельно кнопкой MANIAC и Lives.");
            if (ids.Overlaps(modIds))
                throw new InvalidDataException($"В сборке повторяются моды из файла {fileName}.");

            modIds.UnionWith(ids);
            files.Add(new PackMod(fileName, ids), stagedPath);
        }

        if (files.Count == 0)
            throw new InvalidDataException("В архиве нет JAR-файлов в корне ZIP или папке mods.");
        return files;
    }

    private static void DeleteStaging(DirectoryInfo directory)
    {
        try { directory.Delete(recursive: true); }
        catch (Exception ex) when (ex is IOException or UnauthorizedAccessException) { }
    }

    private sealed record PackCatalog(PackRelease? Pack)
    {
        public Dictionary<string, PackRelease> Profiles { get; init; } = new();
    }
}
