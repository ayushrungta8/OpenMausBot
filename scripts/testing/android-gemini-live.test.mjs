import assert from "node:assert/strict";
import { test } from "node:test";

test("Android's packaged Gemini client streams mic audio, plays replies and stops on server hang-up", async () => {
  const events = [];
  const requests = [];
  const played = [];
  let microphoneStopped = false;
  let micPort;
  let socket;

  globalThis.AndroidLive = {
    event: (...event) => events.push(event),
    relay: (id, body) => requests.push({ id, ...JSON.parse(body) }),
  };
  globalThis.WebSocket = class {
    constructor(url) {
      this.url = url;
      this.sent = [];
      this.readyState = 1;
      socket = this;
    }
    send(body) { this.sent.push(JSON.parse(body)); }
    close() { this.readyState = 3; }
    receive(body) { this.onmessage({ data: JSON.stringify(body) }); }
  };
  Object.defineProperty(globalThis, "navigator", {
    configurable: true,
    value: {
      mediaDevices: {
        async getUserMedia({ audio }) {
          assert.equal(audio.echoCancellation, true);
          return { getTracks: () => [{ stop: () => { microphoneStopped = true; } }] };
        },
      },
    },
  });
  globalThis.AudioContext = class {
    sampleRate = 16_000;
    currentTime = 0;
    audioWorklet = { addModule: async () => {} };
    resume() { return Promise.resolve(); }
    close() { return Promise.resolve(); }
    createMediaStreamSource() { return { connect() {} }; }
    createBuffer(_channels, length, rate) {
      assert.equal(rate, 24_000);
      return { duration: length / rate, copyToChannel: (samples) => played.push([...samples]) };
    }
    createBufferSource() { return { connect() {}, start() {}, stop() {} }; }
  };
  globalThis.AudioWorkletNode = class {
    constructor() { this.port = micPort = {}; }
    disconnect() {}
  };

  await import("../../android/app/src/main/assets/live/android-live.js");
  assert.deepEqual(events, [["ready", ""]]);
  const starting = liveAudio.start({
    type: "gemini",
    session: {
      session_id: "gemini-fixture",
      token: "fixture-ephemeral-token",
      ws_url: "wss://generativelanguage.googleapis.com/ws/fixture",
      model: "models/gemini-fixture",
    },
    relayToken: "fixture-relay-token",
  });
  socket.onopen();
  assert.deepEqual(socket.sent[0], { setup: { model: "models/gemini-fixture", sessionResumption: {} } });
  socket.receive({ setupComplete: {} });
  await starting;
  assert.ok(events.some(([type]) => type === "connected"));

  micPort.onmessage({ data: new Float32Array(2048).fill(0.25) });
  assert.ok(socket.sent.some((packet) => packet.realtimeInput?.audio?.mimeType === "audio/pcm;rate=16000"));
  const beforeMute = socket.sent.length;
  liveAudio.mute(true);
  micPort.onmessage({ data: new Float32Array(2048).fill(0.25) });
  assert.deepEqual(socket.sent.slice(beforeMute), [{ realtimeInput: { audioStreamEnd: true } }]);

  socket.receive({
    serverContent: {
      inputTranscription: { text: "Check the calendar" },
      outputTranscription: { text: "I’ll check." },
      modelTurn: { parts: [{ inlineData: { mimeType: "audio/pcm", data: "AEA=" } }] },
    },
  });
  assert.deepEqual(played, [[0.5]]);
  assert.ok(events.some(([type, text]) => type === "said" && text === "I’ll check."));
  const connectedRequest = requests.find((wire) => wire.events?.[0]?.type === "connected");
  assert.equal(connectedRequest.token, "fixture-relay-token");
  assert.equal(connectedRequest.sessionId, "gemini-fixture");

  const poll = requests.find((wire) => wire.wait);
  liveAudio.reply(poll.id, { closed: true, commands: [{ type: "close" }] });
  assert.equal(socket.readyState, 3);
  assert.equal(microphoneStopped, true);
  assert.deepEqual(events.at(-1), ["ended", "server_ended"]);
});

test("the same Live entry point prepares relay and WebRTC calls from the server selection", async () => {
  const events = [];
  let trackStopped = false;
  const track = { enabled: true, stop: () => { trackStopped = true; } };
  let peer;
  let plays = 0;
  globalThis.AndroidLive = { event: (...event) => events.push(event) };
  Object.defineProperty(globalThis, "navigator", {
    configurable: true,
    value: { mediaDevices: { async getUserMedia() {
      return { getTracks: () => [track], getAudioTracks: () => [track] };
    } } },
  });
  globalThis.MediaStream = class { constructor(tracks) { this.tracks = tracks; } };
  globalThis.document = { createElement: () => ({ async play() { plays++; } }) };
  globalThis.RTCPeerConnection = class {
    constructor() {
      peer = this;
      this.iceGatheringState = "complete";
      this.channel = {};
    }
    addTrack(added) { assert.equal(added, track); }
    createDataChannel(label) {
      assert.equal(label, "oai-events");
      return this.channel;
    }
    async createOffer() { return { type: "offer", sdp: "v=0\r\n" }; }
    async setLocalDescription(description) { this.localDescription = description; }
    async setRemoteDescription(description) { this.remoteDescription = description; }
    close() { this.closed = true; }
  };

  for (const provider of ["gemini", "fish", "elevenlabs"]) {
    await liveAudio.prepare(provider);
    assert.deepEqual(events.at(-1), ["offer", ""]);
    assert.equal(peer, undefined);
  }
  for (const provider of ["openai", "azure", "custom"]) {
    trackStopped = false;
    await liveAudio.prepare(provider);
    assert.deepEqual(events.at(-1), ["offer", "v=0\r\n"]);
    await liveAudio.start({ type: "webrtc", sdp: "v=0\r\nanswer" });
    assert.deepEqual(peer.remoteDescription, { type: "answer", sdp: "v=0\r\nanswer" });
    peer.channel.onopen();
    assert.deepEqual(events.at(-1), ["connected", ""]);
    peer.ontrack({ track });
    liveAudio.mute(true);
    assert.equal(track.enabled, false);
    liveAudio.mute(false);
    assert.equal(track.enabled, true);
    peer.channel.onmessage({ data: '{"type":"session.closed"}' });
    assert.equal(peer.closed, true);
    assert.equal(trackStopped, true);
    assert.deepEqual(events.at(-1), ["ended", "server_ended"]);
  }
  assert.equal(plays, 3);
});
