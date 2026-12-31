/** Small helpers for Fastify's JSON schemas. */
export const text = (maxLength: number) => ({ type: 'string', minLength: 1, maxLength });
export const VERSION = { type: 'string', pattern: '^\\d{1,4}\\.\\d{1,4}\\.\\d{1,4}$' };
export const body = (required: Record<string, object>, optional: Record<string, object> = {}) => ({
  type: 'object', additionalProperties: false, required: Object.keys(required), properties: { ...required, ...optional },
});
