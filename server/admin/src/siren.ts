/**
 * The page's alarm sound. A browser keeps a page silent until someone clicks or types on it, so after a
 * reload an alarm would make no sound. `blocked` says so, and `unlock` works only from a click or key.
 */
let audio: AudioContext | null | undefined;
const listeners = new Set<() => void>();

function context(): AudioContext | null {
  if (audio === undefined) {
    try {
      audio = new AudioContext();
      audio.addEventListener('statechange', () => listeners.forEach((f) => f()));
    } catch {
      audio = null;
    }
  }
  return audio;
}

export const siren = {
  blocked: () => context()?.state !== 'running',
  subscribe: (f: () => void) => { listeners.add(f); return () => { listeners.delete(f); }; },
  unlock: () => { if (siren.blocked()) context()?.resume().catch(() => undefined); },
  /** Three tones. While blocked they would pile up and burst out together later, so none are made. */
  sound() {
    const ctx = context();
    if (ctx?.state !== 'running') return;
    [980, 740, 980].forEach((pitch, i) => {
      const tone = new OscillatorNode(ctx, { type: 'sawtooth', frequency: pitch });
      tone.connect(new GainNode(ctx, { gain: 0.2 })).connect(ctx.destination);
      tone.start(ctx.currentTime + i * 0.3);
      tone.stop(ctx.currentTime + i * 0.3 + 0.25);
    });
  },
};
