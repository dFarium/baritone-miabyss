namespace Orchestrator;

public record LayerPlan(int Number, int MinY, int MaxY);
public record SectorPlan(int Ix, int Iz, int MinX, int MinZ, int MaxX, int MaxZ);

/// <summary>División del área en pisos y sectores, y validación de lo que llega por la API.</summary>
public static class Planner
{
    private const int MaxOpenings = 256;
    const int MaxSectors = 100_000;
    private static readonly string[] Categories = ["stone", "valuables", "potions", "food", "tools", "lava", "crafting", "safe"];
    private const int MaxSafeSpots = 8;

    /// <summary>
    /// Fuera de estas alturas las secciones públicas de DeeperWorld se solapan: lo que se rompe o se guarda ahí se
    /// repite en la sección vecina (docs/18).
    /// </summary>
    public const int LowestY = -224;
    public const int HighestY = 224;

    private static bool Overlaps(int min, int max) => min < LowestY || max > HighestY;

    /// <summary>De arriba hacia abajo; el último piso se queda con lo que sobre.</summary>
    public static IEnumerable<LayerPlan> Layers(Box box, int height)
    {
        var number = 0;
        for (long top = box.Max.Y; top >= box.Min.Y; top -= height)
            yield return new LayerPlan(number++, (int)Math.Max(box.Min.Y, top - height + 1), (int)top);
    }

    public static IEnumerable<SectorPlan> Sectors(Box box, int size)
    {
        var columns = (int)(Width(box.Min.X, box.Max.X) / size);
        var rows = (int)(Width(box.Min.Z, box.Max.Z) / size);
        for (var iz = 0; iz < rows; iz++)
        for (var ix = 0; ix < columns; ix++)
        {
            var x = box.Min.X + ix * size;
            var z = box.Min.Z + iz * size;
            yield return new SectorPlan(ix, iz, x, z, x + size - 1, z + size - 1);
        }
    }

    public static bool IsExcavated(string status) => status is "mined" or "verifying" or "verified";

    /// <summary>
    /// Sectores de un piso a los que llega un worker que está en <paramref name="start"/>: el suyo, y los que tocan
    /// por un lado un sector excavado al que se llega desde el suyo pasando por sectores excavados. No puede salir
    /// del pozo sin eso. No mira si están libres.
    /// </summary>
    public static HashSet<SectorRef> Reachable(IReadOnlyDictionary<SectorRef, string> layer, SectorRef start)
    {
        var reachable = new HashSet<SectorRef> { start };
        var visited = new HashSet<SectorRef> { start };
        var queue = new Queue<SectorRef>([start]);
        while (queue.TryDequeue(out var current))
        {
            var excavated = IsExcavated(layer[current]);
            SectorRef[] sides =
            [
                new(current.Ix - 1, current.Iz), new(current.Ix + 1, current.Iz),
                new(current.Ix, current.Iz - 1), new(current.Ix, current.Iz + 1),
            ];
            foreach (var side in sides)
            {
                if (!layer.TryGetValue(side, out var status)) continue;
                if (excavated) reachable.Add(side);
                if (IsExcavated(status) && visited.Add(side)) queue.Enqueue(side);
            }
        }
        return reachable;
    }

    private static long Width(int min, int max) => (long)max - min + 1;

    public static List<string> Validate(CreateProjectRequest request)
    {
        var errors = new List<string>();
        if (string.IsNullOrWhiteSpace(request.Name)) errors.Add("name: falta el nombre");
        if (request.LayerHeight <= 0) errors.Add("layerHeight: debe ser positivo");
        if (request.SectorSize <= 0) errors.Add("sectorSize: debe ser positivo");

        var box = request.Box;
        if (box.Min.X > box.Max.X || box.Min.Y > box.Max.Y || box.Min.Z > box.Max.Z)
            errors.Add("box: min no puede superar a max");
        else if (Overlaps(box.Min.Y, box.Max.Y))
            errors.Add($"box: Y debe estar entre {LowestY} y {HighestY}; fuera, el mapa repite los bloques en otra sección");
        else if (request.SectorSize > 0 && request.LayerHeight > 0)
        {
            var width = Width(box.Min.X, box.Max.X);
            var depth = Width(box.Min.Z, box.Max.Z);
            var height = Width(box.Min.Y, box.Max.Y);
            if (width % request.SectorSize != 0 || depth % request.SectorSize != 0)
                errors.Add($"box: el área debe ser múltiplo de {request.SectorSize} en X y Z");
            // En coma flotante para que un área absurda no desborde la cuenta.
            else if ((double)(width / request.SectorSize) * (depth / request.SectorSize)
                     * ((height + request.LayerHeight - 1) / request.LayerHeight) > MaxSectors)
                errors.Add($"box: saldrían más de {MaxSectors} sectores");
        }

        errors.AddRange(ValidateSites(request.Storage, request.Openings));
        if (request.Server is { } server && Servers.Normalize(server) is null)
            errors.Add("server: se espera host o host:puerto");

        if (request.Ramp is { } ramp)
        {
            if (!Ramp.Sides.Contains(ramp.Side)) errors.Add($"ramp.side: north, south, east o west, no '{ramp.Side}'");
            else if (errors.Count == 0 && Ramp.Length(box, ramp.Side) < Ramp.MinSide)
                errors.Add($"ramp: el lado debe medir al menos {Ramp.MinSide}");
        }

        errors.AddRange(Validate(request.ActiveWorkers, request.MaxBlocksPerSecond, request.StoneQuota, request.CobbleQuota));
        return errors;
    }

    /// <summary>Los sitios y los accesos, que se pueden corregir después de crear el proyecto.</summary>
    public static List<string> ValidateSites(IReadOnlyList<StorageLocation>? sites, IReadOnlyList<Box>? accesses)
    {
        var errors = new List<string>();
        foreach (var storage in sites ?? [])
            if (storage is null || !Categories.Contains(storage.Category))
                errors.Add($"storage: categoría desconocida '{storage?.Category}'");

        if ((sites ?? []).Any(s => s is { Chest: { } c, Stand: { } p } && (Overlaps(c.Y, c.Y) || Overlaps(p.Y, p.Y))))
            errors.Add($"storage: Y debe estar entre {LowestY} y {HighestY}");

        // La estación de lava destruye piedra: `chest` es la casilla de la lava y `stand`, donde se para el worker.
        var lava = (sites ?? []).Where(s => s?.Category == "lava").ToList();
        if (lava.Count > 1) errors.Add("storage: como mucho una estación de lava");
        if (lava.Count > 0 && !(sites ?? []).Any(s => s?.Category == "stone"))
            errors.Add("storage: la estación de lava necesita algún cofre de piedra");
        if (lava.Any(s => s is { Chest: { } cell, Stand: { } stand } && stand.X == cell.X && stand.Z == cell.Z
                          && (stand.Y == cell.Y || stand.Y == cell.Y + 1L)))
            errors.Add("storage: el punto donde pararse no puede ser la casilla de la lava ni la de encima");

        // La mesa donde se compacta: `chest` es la mesa y `stand`, donde se para el worker.
        var crafting = (sites ?? []).Where(s => s?.Category == "crafting").ToList();
        if (crafting.Count > 1) errors.Add("storage: como mucho una mesa de trabajo");
        if (crafting.Any(s => s is { Chest: { } table, Stand: { } stand } && stand == table))
            errors.Add("storage: el punto donde pararse no puede ser la casilla de la mesa de trabajo");

        // El cuarto seguro: cada entrada es un sitio donde esperar, `stand`; `chest` no se usa.
        if ((sites ?? []).Count(s => s?.Category == "safe") > MaxSafeSpots)
            errors.Add($"storage: como mucho {MaxSafeSpots} sitios en el cuarto seguro");

        var openings = accesses ?? [];
        if (openings.Count > MaxOpenings) errors.Add($"openings: como mucho {MaxOpenings}");
        else if (openings.Any(o => o is not { Min: not null, Max: not null }
                                   || o.Min.X > o.Max.X || o.Min.Y > o.Max.Y || o.Min.Z > o.Max.Z))
            errors.Add("openings: cada caja necesita min y max, y min no puede superar a max");
        return errors;
    }

    public static IEnumerable<string> Validate(int activeWorkers, double maxBlocksPerSecond, int stoneQuota, int cobbleQuota)
    {
        if (activeWorkers <= 0) yield return "activeWorkers: debe ser positivo";
        // Como máximo una rotura por tick.
        if (maxBlocksPerSecond is not (> 0 and <= 20)) yield return "maxBlocksPerSecond: entre 0 (sin incluir) y 20";
        if (stoneQuota <= 0) yield return "stoneQuota: debe ser positivo";
        if (cobbleQuota <= 0) yield return "cobbleQuota: debe ser positivo";
    }
}
