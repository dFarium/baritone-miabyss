using System.Globalization;
using System.Text.RegularExpressions;

namespace Orchestrator;

/// <summary>Las direcciones de los servidores de destino: `host` o `host:puerto`, sin IPv6.</summary>
public static partial class Servers
{
    /// <summary>Permitido siempre: no está en la tabla y no se puede borrar.</summary>
    public const string Local = "127.0.0.1";

    [GeneratedRegex(@"^(?=.{1,253}(:|$))[a-z0-9_]([a-z0-9_-]*[a-z0-9_])?(\.[a-z0-9_]([a-z0-9_-]*[a-z0-9_])?)*(:[0-9]{1,5})?$")]
    private static partial Regex Format();

    /// <returns>La dirección en minúsculas y sin espacios alrededor, o null si no es válida.</returns>
    public static string? Normalize(string address)
    {
        var text = address.Trim().ToLowerInvariant();
        if (!Format().IsMatch(text)) return null;
        var colon = text.IndexOf(':');
        if (colon < 0) return text;
        var port = int.Parse(text.AsSpan(colon + 1), CultureInfo.InvariantCulture);
        return port is > 0 and <= 65535 ? $"{text[..colon]}:{port}" : null;
    }
}
