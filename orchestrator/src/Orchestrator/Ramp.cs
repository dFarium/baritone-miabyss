namespace Orchestrator;

/// <summary>
/// La rampa al fondo del volumen (docs/08): baja un bloque por paso por fuera de un lado del área, serpenteando.
/// Es la única fuente del trazado; el mod y el banco de pruebas lo reciben en la configuración.
/// </summary>
public static class Ramp
{
    /// <summary>Número del «piso» en que se reparte la excavación de la rampa: antes que cualquier otro.</summary>
    public const int Layer = -1;
    /// <summary>Casillas que se despejan en cada punto: pies, cabeza y una más para bajar el escalón.</summary>
    public const int Height = 3;
    public const int MinSide = 4;
    public static readonly string[] Sides = ["north", "south", "east", "west"];

    /// <summary>Puntos donde se pisan los pies, de arriba abajo, uno más abajo cada vez.</summary>
    public static List<Position> Plan(Box box, string side)
    {
        var alongX = side is "north" or "south";
        var start = alongX ? box.Min.X : box.Min.Z;
        var length = Length(box, side);
        var edge = side switch { "north" => box.Min.Z, "south" => box.Max.Z, "west" => box.Min.X, _ => box.Max.X };
        var outward = side is "north" or "west" ? -1 : 1;

        var points = new List<Position>();
        var y = box.Max.Y;
        // t avanza a lo largo del lado; row cuenta las filas hacia fuera del área, desde 1.
        void Step(long t, int row)
        {
            var along = (int)(start + t);
            var across = edge + outward * row;
            if (y >= box.Min.Y) points.Add(alongX ? new Position(along, y, across) : new Position(across, y, along));
            y--;
        }

        long position = 0;
        var direction = 1;
        while (y >= box.Min.Y)
        {
            Step(position, 1);
            if (position + direction >= 0 && position + direction < length)
            {
                position += direction;
                continue;
            }
            // La esquina se rodea por la segunda fila: volver por la primera enseguida cortaría los peldaños de arriba.
            Step(position, 2);
            Step(position - direction, 2);
            direction = -direction;
            position += direction;
        }
        return points;
    }

    public static long Length(Box box, string side) => side is "north" or "south"
        ? (long)box.Max.X - box.Min.X + 1
        : (long)box.Max.Z - box.Min.Z + 1;

    /// <summary>La caja que envuelve todo lo que se despeja: es el «sector» con que se reparte.</summary>
    public static Box Bounds(IReadOnlyList<Position> points) => new(
        new Position(points.Min(p => p.X), points.Min(p => p.Y), points.Min(p => p.Z)),
        new Position(points.Max(p => p.X), points.Max(p => p.Y) + Height - 1, points.Max(p => p.Z)));
}
