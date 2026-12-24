import { createServer, type Socket } from "node:net";
import { createInterface } from "node:readline";
import { HOST } from "./config.ts";

export type Message = { readonly type: string; readonly [key: string]: unknown };

interface Waiter { readonly type: string; readonly id: string | undefined; resolve(m: Message): void; reject(e: Error): void }

/** Canal con `bench-client`: líneas JSON por la interfaz local. */
export class ClientChannel {
  #socket: Socket | null = null;
  /** Puede haber varias esperas a la vez: el fin de la corrida y la confirmación de una orden. */
  #waiting: Waiter[] = [];
  #server = createServer((socket) => {
    this.#socket = socket;
    socket.on("error", () => undefined);
    // Un juego que se descartó a propósito (`detach`) no hace fallar a nadie.
    socket.on("close", () => { if (socket === this.#socket) this.fail("el cliente cerró la conexión"); });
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
    else {
      const i = this.#waiting.findIndex((w) => w.type === message.type && w.id === message.id);
      if (i >= 0) this.#waiting.splice(i, 1)[0]!.resolve(message);
    }
  }
  fail(reason: string): void {
    for (const waiter of this.#waiting.splice(0)) waiter.reject(new Error(reason));
  }
  /** Olvida la conexión actual sin dar por fallidas las esperas: el juego se va a cerrar y abrir de nuevo. */
  detach(): void {
    const socket = this.#socket;
    this.#socket = null;
    socket?.destroy();
  }
  expect(type: string, timeoutMs: number, id?: string): Promise<Message> {
    return new Promise<Message>((resolve, reject) => {
      const waiter: Waiter = {
        type, id,
        resolve: (m) => { clearTimeout(timer); resolve(m); },
        reject: (e) => { clearTimeout(timer); reject(e); },
      };
      const timer = setTimeout(() => {
        this.#waiting = this.#waiting.filter((other) => other !== waiter);
        waiter.reject(new Error(`el cliente no envió "${type}" a tiempo`));
      }, timeoutMs);
      this.#waiting.push(waiter);
    });
  }
  send(message: Message): void { this.#socket?.write(JSON.stringify(message) + "\n"); }
  get connected(): boolean { return this.#socket !== null && !this.#socket.destroyed; }
  close(): void { this.#socket?.destroy(); this.#server.close(); }
}
