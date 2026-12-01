// OpenMausBot desktop Live transport, ported from src/lib at 8f68dec392.
const MIC_RATE = 16e3;
const SPEAKER_RATE = 24e3;
const MIC_CHUNK = MIC_RATE / 10;
const WORKLET = `registerProcessor("omb-mic", class extends AudioWorkletProcessor {
  process(inputs) { const c = inputs[0] && inputs[0][0]; if (c) this.port.postMessage(c.slice(0)); return true; }
});`;
class MicResampler {
  step;
  position = 0;
  last = 0;
  pending = [];
  constructor(inputRate) {
    this.step = inputRate / MIC_RATE;
  }
  /** Returns whole chunks of MIC_CHUNK samples ready to send. */
  push(input) {
    const at = (i) => i < 0 ? this.last : input[i];
    while (this.position < input.length - 1) {
      const base = Math.floor(this.position);
      const frac = this.position - base;
      const value = at(base) + (at(base + 1) - at(base)) * frac;
      this.pending.push(Math.max(-1, Math.min(1, value)));
      this.position += this.step;
    }
    this.position -= input.length;
    if (input.length) this.last = input[input.length - 1];
    const chunks = [];
    while (this.pending.length >= MIC_CHUNK) {
      const samples = this.pending.splice(0, MIC_CHUNK);
      const pcm = new Int16Array(samples.length);
      samples.forEach((s, i) => pcm[i] = s < 0 ? s * 32768 : s * 32767);
      chunks.push(pcm.buffer);
    }
    return chunks;
  }
  /** Forgets the samples not yet sent as a chunk. */
  drop() {
    this.pending = [];
  }
}
function pcm16ToFloat(pcm) {
  const view = new DataView(pcm);
  const out = new Float32Array(Math.floor(pcm.byteLength / 2));
  for (let i = 0; i < out.length; i++) out[i] = view.getInt16(i * 2, true) / 32768;
  return out;
}
function browserGeminiAudio(speakerRate = SPEAKER_RATE) {
  let context = new AudioContext();
  let stream = null;
  let node = null;
  let resampler = null;
  const playing = /* @__PURE__ */ new Set();
  let nextAt = 0;
  const audio = {
    onIdle: null,
    async startMic(onChunk) {
      stream = await navigator.mediaDevices.getUserMedia({ audio: { echoCancellation: true, noiseSuppression: true, autoGainControl: true } });
      if (!context) return void stream.getTracks().forEach((track) => track.stop());
      await context.resume().catch(() => void 0);
      const url = URL.createObjectURL(new Blob([WORKLET], { type: "application/javascript" }));
      try {
        await context.audioWorklet.addModule(url);
      } finally {
        URL.revokeObjectURL(url);
      }
      if (!context) return;
      const mic = new MicResampler(context.sampleRate);
      resampler = mic;
      node = new AudioWorkletNode(context, "omb-mic");
      node.port.onmessage = (event) => mic.push(event.data).forEach(onChunk);
      context.createMediaStreamSource(stream).connect(node);
    },
    dropMic() {
      resampler?.drop();
    },
    play(pcm) {
      if (!context) return;
      const samples = pcm16ToFloat(pcm);
      if (!samples.length) return;
      const buffer = context.createBuffer(1, samples.length, speakerRate);
      buffer.copyToChannel(samples, 0);
      const source = context.createBufferSource();
      source.buffer = buffer;
      source.connect(context.destination);
      nextAt = Math.max(nextAt, context.currentTime);
      source.start(nextAt);
      nextAt += buffer.duration;
      playing.add(source);
      source.onended = () => {
        playing.delete(source);
        if (!playing.size) audio.onIdle?.();
      };
    },
    flush() {
      for (const source of playing) {
        source.onended = null;
        try {
          source.stop();
        } catch {
        }
      }
      playing.clear();
      nextAt = 0;
    },
    idle: () => playing.size === 0,
    close() {
      audio.flush();
      node?.disconnect();
      node = null;
      stream?.getTracks().forEach((track) => track.stop());
      stream = null;
      void context?.close().catch(() => void 0);
      context = null;
    }
  };
  return audio;
}
export {
  MicResampler,
  browserGeminiAudio,
  pcm16ToFloat
};
