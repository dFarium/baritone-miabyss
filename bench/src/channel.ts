import { createServer, type Socket } from "node:net";
import { createInterface } from "node:readline";
import { HOST } from "./config.ts";

export type Message = { readonly type: string; readonly [key: string]: unknown };

/** Canal con `bench-client`: líneas JSON por la interfaz local. */
export class ClientChannel {
  #socket: Socket | null = null;
  #waiting: { type: string; id: string | undefined; resolve(m: Message): void; reject(e: Error): void } | null = null;
  #server = createServer((socket) => {
    this.#socket = socket;
    socket.on("error", () => undefined);
    socket.on("close", () => this.fail("el cliente cerró la conexión"));
    // readline repite los errores del socket en su propia interfaz: al cerrarse, el juego puede cortar la conexión.
    createInterface({ input: socket }).on("error", () => undefined).on("line", (line) => this.#receive(JSON.parse(line) as Message));
  });
  onMove: (message: Message) => void = () => undefined;
  /** Avisos de sector terminado: llegan mientras se espera el fin de la corrida. */
  onSector: (message: Message) => void = () => undefined;
  onPass: (message: Message) => void = () => undefined;
  onFloor: (message: Message) => void = () => undefined;

  async listen(): Promise<number> {
    await new Promise<void>((resolve) => this.#server.listen(0, HOST, resolve));
    return (this.#server.address() as { port: number }).port;
  }
  #receive(message: Message): void {
    if (message.type === "move") this.onMove(message);
    else if (message.type === "sector") this.onSector(message);
    else if (message.type === "pasada") this.onPass(message);
    else if (message.type === "piso") this.onFloor(message);
    else if (message.type === "error") this.fail(String(message.message));
    else if (this.#waiting?.type === message.type && this.#waiting.id === message.id) { this.#waiting.resolve(message); this.#waiting = null; }
  }
  fail(reason: string): void {
    this.#waiting?.reject(new Error(reason));
    this.#waiting = null;
  }
  expect(type: string, timeoutMs: number, id?: string): Promise<Message> {
    return new Promise<Message>((resolve, reject) => {
      const timer = setTimeout(() => this.fail(`el cliente no envió "${type}" a tiempo`), timeoutMs);
      this.#waiting = {
        type, id,
        resolve: (m) => { clearTimeout(timer); resolve(m); },
        reject: (e) => { clearTimeout(timer); reject(e); },
      };
    });
  }
  send(message: Message): void { this.#socket?.write(JSON.stringify(message) + "\n"); }
  get connected(): boolean { return this.#socket !== null && !this.#socket.destroyed; }
  close(): void { this.#socket?.destroy(); this.#server.close(); }
}
