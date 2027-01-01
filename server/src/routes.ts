/** Asks for the way from one point to another. The only file that knows the supplier, Google's Routes API. */
export interface Point { lat: number; lon: number }
/** `line` is Google's encoded polyline. */
export interface Route { seconds: number; metres: number; line: string; walk: boolean }
/** Null whenever there is no answer, for any reason. */
export type Router = (from: Point, to: Point, walk: boolean) => Promise<Route | null>;

const URL = 'https://routes.googleapis.com/directions/v2:computeRoutes';
const PAUSE_AFTER = 10;
const PAUSE_MS = 60_000;
const LONGEST_LINE = 20_000;

const end = ({ lat, lon }: Point) => ({ location: { latLng: { latitude: lat, longitude: lon } } });

function routeFrom(body: any, walk: boolean): Route | null {
  const r = body?.routes?.[0];
  const seconds = Number(/^(\d+(?:\.\d+)?)s$/.exec(r?.duration)?.[1]);
  const line = r?.polyline?.encodedPolyline;
  // Google leaves out a distance of zero.
  const metres = Math.round(r?.distanceMeters ?? 0);
  if (!Number.isFinite(seconds) || !Number.isFinite(metres) || typeof line !== 'string' || line.length > LONGEST_LINE) return null;
  return { seconds: Math.round(seconds), metres, line, walk };
}

export function googleRouter(key: string, log: (line: string) => void, { fetch = globalThis.fetch, now = Date.now, timeoutMs = 5_000 } = {}): Router {
  let failures = 0, pausedUntil = 0;
  return async (from, to, walk) => {
    if (now() < pausedUntil) return null;
    // Never log what was asked, answered or thrown: it may name a place.
    let why = 'no answer';
    try {
      const r = await fetch(URL, {
        method: 'POST',
        headers: { 'content-type': 'application/json', 'x-goog-api-key': key, 'x-goog-fieldmask': 'routes.duration,routes.distanceMeters,routes.polyline.encodedPolyline' },
        body: JSON.stringify({ origin: end(from), destination: end(to), travelMode: walk ? 'WALK' : 'DRIVE', ...(walk ? {} : { routingPreference: 'TRAFFIC_AWARE' }) }),
        signal: AbortSignal.timeout(timeoutMs),
      });
      const body: any = r.ok ? await r.json() : null;
      const route = routeFrom(body, walk);
      // No road or path between the two is an answer as well.
      if (route || body && !body.routes?.length) {
        failures = 0;
        return route;
      }
      why = r.ok ? 'not understood' : String(r.status);
    } catch { /* No answer in time, or not one that can be read. */ }
    log(`error routes ${why}`);
    if (++failures >= PAUSE_AFTER) {
      failures = 0;
      pausedUntil = now() + PAUSE_MS;
      log('routes paused for a minute');
    }
    return null;
  };
}
