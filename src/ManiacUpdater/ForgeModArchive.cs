using System.IO.Compression;

namespace ManiacUpdater;

internal static class ForgeModArchive
{
    internal static HashSet<string> ReadIds(string jarPath)
    {
        var ids = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        try
        {
            using var archive = ZipFile.OpenRead(jarPath);
            var entry = archive.GetEntry("META-INF/mods.toml") ??
                        archive.Entries.FirstOrDefault(e =>
                            string.Equals(e.FullName, "META-INF/mods.toml", StringComparison.OrdinalIgnoreCase));
            if (entry is null) return ids;

            using var reader = new StreamReader(entry.Open());
            var text = reader.ReadToEnd();
            var insideModsSection = false;
            foreach (var line in text.Split('\n'))
            {
                var trimmed = line.Trim();
                if (trimmed.StartsWith("[", StringComparison.Ordinal))
                {
                    insideModsSection = string.Equals(trimmed.Split('#', 2)[0].TrimEnd(), "[[mods]]",
                        StringComparison.OrdinalIgnoreCase);
                    continue;
                }

                // Only read modId from [[mods]] declarations. Forge dependency
                // blocks also contain modId keys and must not identify this JAR.
                if (!insideModsSection) continue;

                var equals = trimmed.IndexOf('=');
                if (equals < 0 || !string.Equals(trimmed[..equals].Trim(), "modId", StringComparison.OrdinalIgnoreCase))
                    continue;

                var value = trimmed[(equals + 1)..].Trim();
                if (value.Length == 0 || value[0] is not ('"' or '\'')) continue;
                var lastQuote = value.IndexOf(value[0], 1);
                if (lastQuote > 1)
                {
                    var id = value[1..lastQuote].Trim();
                    if (!string.IsNullOrWhiteSpace(id)) ids.Add(id);
                }
            }
        }
        catch
        {
            // An unreadable or non-Forge JAR is never treated as one of our mods.
        }

        return ids;
    }
}
