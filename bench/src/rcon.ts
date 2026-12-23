import { connect, type Socket } from "node:net";

const TYPE = { response: 0, command: 2, login: 3 } as const;

export interface RconPacket { readonly id: number; readonly type: number; readonly body: string }

export function encodePacket(id: number, type: number, body: string): Buffer {
  const payload = Buffer.from(body, "utf8");
  const packet = Buffer.alloc(14 + payload.length);
  packet.writeInt32LE(10 + payload.length, 0);
  packet.writeInt32LE(id, 4);
  packet.writeInt32LE(type, 8);
  payload.copy(packet, 12);
  return packet;
}

/** Extrae los paquetes completos; `rest` queda para el siguiente fragmento TCP. */
export function decodePackets(buffer: Buffer): { packets: RconPacket[]; rest: Buffer } {
  const packets: RconPacket[] = [];
  let offset = 0;
  while (buffer.length - offset >= 4) {
    const length = buffer.readInt32LE(offset);
    if (length < 10) throw new Error(`Paquete RCON inválido: longitud ${length}`);
    if (buffer.length - offset < 4 + length) break;
    packets.push({
      id: buffer.readInt32LE(offset + 4),
      type: buffer.readInt32LE(offset + 8),
      body: buffer.toString("utf8", offset + 12, offset + 2 + length),
    });
    offset += 4 + length;
  }
  return { packets, rest: buffer.subarray(offset) };
}

interface Pending { readonly resolve: (p: RconPacket) => void; readonly reject: (e: Error) => void }

/** Cliente RCON secuencial: un comando en vuelo a la vez, con respuestas de un solo paquete. */
export class Rcon {
  readonly #socket: Socket;
  #buffer: Buffer = Buffer.alloc(0);
  #nextId = 1;
  #pending: Pending | null = null;
  #queue: Promise<unknown> = Promise.resolve();

  private constructor(socket: Socket) {
    this.#socket = socket;
    socket.on("data", (chunk: Buffer) => {
      try {
        const { packets, rest } = decodePackets(Buffer.concat([this.#buffer, chunk]));
        this.#buffer = rest;
        for (const packet of packets) this.#settle((p) => p.resolve(packet));
      } catch (error) {
        socket.destroy(error as Error);
      }
    });
    socket.on("error", (error) => this.#settle((p) => p.reject(error)));
    socket.on("close", () => this.#settle((p) => p.reject(new Error("Conexión RCON cerrada"))));
  }

  static async connect(host: string, port: number, password: string): Promise<Rcon> {
    const socket = connect({ host, port, noDelay: true });
    await new Promise<void>((resolve, reject) => {
      socket.once("connect", resolve);
      socket.once("error", reject);
    });
    const rcon = new Rcon(socket);
    const reply = await rcon.#send(TYPE.login, password);
    if (reply.id === -1) {
      socket.destroy();
      throw new Error("RCON rechazó la contraseña");
    }
    return rcon;
  }

  command(command: string): Promise<string> {
    const result = this.#queue.then(async () => (await this.#send(TYPE.command, command)).body);
    this.#queue = result.catch(() => undefined);
    return result;
  }

  close(): void {
    this.#socket.destroy();
  }

  #settle(action: (pending: Pending) => void): void {
    const pending = this.#pending;
    this.#pending = null;
    if (pending) action(pending);
  }

  #send(type: number, body: string): Promise<RconPacket> {
    if (this.#socket.destroyed) return Promise.reject(new Error("Conexión RCON cerrada"));
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => this.#socket.destroy(new Error(`RCON sin respuesta: ${body.slice(0, 80)}`)), 30_000);
      const done = <T>(fn: (v: T) => void) => (value: T) => { clearTimeout(timer); fn(value); };
      this.#pending = { resolve: done(resolve), reject: done(reject) };
      this.#socket.write(encodePacket(this.#nextId++, type, body));
    });
  }
}
