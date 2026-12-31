/** A request turned down for a reason the caller should be told. */
export class Refusal extends Error {
  status: number;
  body: { error: string } & Record<string, unknown>;
  constructor(status: number, error: string, more: Record<string, unknown> = {}) {
    super(error);
    this.status = status;
    this.body = { error, ...more };
  }
}
