import { connect } from "node:net";
import { HOST } from "./config.ts";
import { median, percentile } from "./stats.ts";

export function varInt(value: number): Buffer {
  const bytes: number[] = [];
  let rest = value >>> 0;
  do {
    const byte = rest & 0x7f;
    rest >>>= 7;
    bytes.push(rest ? byte | 0x80 : byte);
  } while (rest);
  return Buffer.from(bytes);
}

const frame = (id: number, ...parts: Buffer[]): Buffer => {
  const body = Buffer.concat([varInt(id), ...parts]);
  return Buffer.concat([varInt(body.length), body]);
};

/** Longitud total de la primera trama del protocolo, o null si aún no llegó completa. */
export function frameLength(buffer: Buffer): number | null {
  let value = 0;
  for (let i = 0; i < 5; i++) {
    const byte = buffer[i];
    if (byte === undefined) return null;
    value |= (byte & 0x7f) << (7 * i);
    if (!(byte & 0x80)) return buffer.length >= i + 1 + value ? i + 1 + value : null;
  }
  throw new Error("VarInt inválido");
}

/**
 * Mide ping -> pong con el protocolo de estado de Minecraft: recorre el mismo camino que el juego
 * y no necesita un jugador conectado. La conexión ya está establecida cuando se inicia el reloj.
 */
export function pingOnce(port: number): Promise<number> {
  return new Promise((resolve, reject) => {
    const socket = connect({ host: HOST, port, noDelay: true });
    let buffer: Buffer = Buffer.alloc(0);
    let sentAt: number | null = null;
    socket.setTimeout(10_000, () => socket.destroy(new Error("Ping sin respuesta")));
    socket.once("error", reject);
    socket.once("close", () => reject(new Error("El servidor cerró la conexión de ping")));
    socket.once("connect", () => {
      const host = Buffer.from(HOST);
      const portBytes = Buffer.alloc(2);
      portBytes.writeUInt16BE(port);
      // Handshake (protocolo -1: solo consulta de estado) seguido de la petición de estado.
      socket.write(Buffer.concat([
        frame(0, varInt(-1), varInt(host.length), host, portBytes, varInt(1)),
        frame(0),
      ]));
    });
    socket.on("data", (chunk: Buffer) => {
      buffer = Buffer.concat([buffer, chunk]);
      const length = frameLength(buffer);
      if (length === null) return;
      if (sentAt !== null) {
        resolve(performance.now() - sentAt);
        socket.destroy();
        return;
      }
      buffer = buffer.subarray(length);
      sentAt = performance.now();
      socket.write(frame(1, Buffer.alloc(8)));
    });
  });
}

export interface RttSummary { readonly samples: number; readonly p5: number; readonly median: number; readonly p95: number }

/** Lanza las muestras escalonadas para que no compitan entre sí por el mismo instante. */
export async function measureRtt(port: number, samples = 60): Promise<RttSummary> {
  await Promise.all([pingOnce(port), pingOnce(port), pingOnce(port)]);
  const values = await Promise.all(Array.from({ length: samples }, async (_, i) => {
    await new Promise((resolve) => setTimeout(resolve, i * 10));
    return pingOnce(port);
  }));
  return { samples, p5: percentile(values, 5), median: median(values), p95: percentile(values, 95) };
}
