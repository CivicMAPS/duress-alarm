import { expect, test } from 'vitest';
import { googleRouter } from '../src/routes.ts';

// In the open ocean.
const from = { lat: 0.0123, lon: 0.0717 }, to = { lat: 0.0456, lon: 0.0717 };
const answer = (routes: unknown, status = 200) => new Response(JSON.stringify({ routes }), { status });
const good = () => answer([{ duration: '165s', distanceMeters: 1_912, polyline: { encodedPolyline: '_p~iF~ps|U' } }]);

function setup(reply: (signal: AbortSignal) => Response | Promise<Response>, timeoutMs?: number) {
  const asked: { url: string; init: any }[] = [], logged: string[] = [], clock = { now: 0 };
  const route = googleRouter('the-key', (l) => logged.push(l), {
    timeoutMs, now: () => clock.now,
    fetch: (async (url: string, init: any) => { asked.push({ url, init }); return reply(init.signal); }) as never,
  });
  return { route, asked, logged, clock };
}

test('a drive is asked for with traffic, and a walk without', async () => {
  const { route, asked } = setup(good);
  expect(await route(from, to, false)).toEqual({ seconds: 165, metres: 1_912, line: '_p~iF~ps|U', walk: false });
  expect(await route(from, to, true)).toMatchObject({ walk: true });
  const [drive, walk] = asked.map((a) => JSON.parse(a.init.body));
  const ends = { origin: { location: { latLng: { latitude: 0.0123, longitude: 0.0717 } } }, destination: { location: { latLng: { latitude: 0.0456, longitude: 0.0717 } } } };
  expect(drive).toEqual({ ...ends, travelMode: 'DRIVE', routingPreference: 'TRAFFIC_AWARE' });
  expect(walk).toEqual({ ...ends, travelMode: 'WALK' });
  expect(asked[0]!.url).toBe('https://routes.googleapis.com/directions/v2:computeRoutes');
  expect(asked[0]!.init.method).toBe('POST');
  expect(asked[0]!.init.headers).toMatchObject({ 'x-goog-api-key': 'the-key', 'x-goog-fieldmask': 'routes.duration,routes.distanceMeters,routes.polyline.encodedPolyline' });
});

test('a refusal, a timeout, an empty or a strange answer is no route, and no coordinate or key is logged', async () => {
  const hang = (signal: AbortSignal) => new Promise<Response>((_, no) => signal.addEventListener('abort', () => no(signal.reason)));
  for (const reply of [
    () => answer([], 403), () => answer([]), () => answer(undefined), () => new Response('not json'), () => { throw new TypeError(`no way to ${to.lat}`); }, hang,
    () => answer([{ duration: 'soon', distanceMeters: 5, polyline: { encodedPolyline: 'x' } }]), () => answer([{ duration: '5s' }]),
  ]) {
    const { route, logged } = setup(reply, 30);
    expect(await route(from, to, false)).toBeNull();
    expect(logged.join()).not.toMatch(/0\.0|the-key/);
  }
  const { route, logged } = setup(() => answer([], 403));
  await route(from, to, false);
  expect(logged).toEqual(['error routes 403']);
});

test('places that no road joins are an answer, not a failure', async () => {
  const { route, asked, logged } = setup(() => new Response('{}'));
  for (let i = 0; i < 11; i++) expect(await route(from, to, false)).toBeNull();
  expect(asked).toHaveLength(11);
  expect(logged).toEqual([]);
});

test('ten failures in a row pause requests for a minute', async () => {
  let fine = false;
  const { route, asked, logged, clock } = setup(() => fine ? good() : answer([], 500));
  for (let i = 0; i < 9; i++) await route(from, to, false);
  fine = true;
  expect(await route(from, to, false)).not.toBeNull();
  fine = false;
  for (let i = 0; i < 10; i++) await route(from, to, false);
  expect(asked).toHaveLength(20);
  expect(logged.at(-1)).toBe('routes paused for a minute');
  fine = true;
  clock.now = 59_999;
  expect(await route(from, to, false)).toBeNull();
  expect(asked).toHaveLength(20);
  clock.now = 60_000;
  expect(await route(from, to, false)).not.toBeNull();
});
