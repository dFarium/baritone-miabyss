# mining-probe

Mod de Fabric para Minecraft 1.21.11 que **solo registra**. No envía paquetes, no mueve al jugador, no rompe bloques y no muestra en pantalla lo que detecta. Únicamente avisa en tu chat, solo para ti, de que está registrando.

Los registros quedan en `minecraft/mining-probe/<fecha>.jsonl`, dentro de la instancia, y no salen de tu PC.

| Se registra | Para qué |
|---|---|
| Versión, marca y paquetes de datos del servidor | Saber qué versión corre de verdad |
| Cada rotura, su confirmación y las actualizaciones a menos de 16 bloques | Causa del parpadeo y latencia |
| Tu estado en cada tick mientras minas: suelo, Haste, herramienta, objetivo | Ver dónde se pierde el instaminado |
| Entidades a menos de 32 bloques: tipo base, nombre, modelo, equipo, vida, posición | Reconocer mobs personalizados |
| Daño que recibes y quién lo causa, efectos y sonidos de criaturas | Seguridad de los workers |
| Inventario, clics y ventanas | Funcionamiento de las mochilas y las pociones |

No se registran chunks, otros jugadores ni el chat, salvo el aviso de veta encontrada.

## Uso

```
./gradlew build                      # jar en build/libs/
cd ../bench
npm run analyze                      # último registro de la instancia de Prism
npm run analyze -- ruta/al/registro.jsonl
npm run probe:selftest               # prueba con un cliente real contra un servidor local
```

`src/selftest` mina de forma automática para probar el registro. Solo funciona contra 127.0.0.1 y no forma parte del jar.
