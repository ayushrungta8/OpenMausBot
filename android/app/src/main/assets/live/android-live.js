import { FishCall } from "./live-call-fish.js";
import { startGeminiLiveSession } from "./live-call-gemini.js";
import { startElevenLabsLiveSession } from "./live-call-elevenlabs.js";

const pending = new Map();
const relayedProviders = new Set(["fish", "gemini", "elevenlabs"]);
let nextRequest = 0;
let call;
let peer;
let microphone;
let speaker;
let heard = "";
let said = "";

function stopPeer() {
  peer?.close();
  peer = undefined;
  microphone?.getTracks().forEach((track) => track.stop());
  microphone = undefined;
  if (speaker) speaker.srcObject = null;
  speaker = undefined;
}

function close(reason) {
  stopPeer();
  call?.close();
  call = undefined;
  for (const { reject } of pending.values()) reject(new Error("Call ended"));
  pending.clear();
  if (reason) AndroidLive.event("ended", reason);
}

function iceGathered(connection) {
  if (connection.iceGatheringState === "complete") return Promise.resolve();
  return new Promise((resolve) => {
    const timer = setTimeout(finish, 10_000);
    function finish() {
      clearTimeout(timer);
      connection.removeEventListener("icegatheringstatechange", changed);
      resolve();
    }
    function changed() {
      if (connection.iceGatheringState === "complete") finish();
    }
    connection.addEventListener("icegatheringstatechange", changed);
  });
}

async function makeOffer() {
  try {
    microphone = await navigator.mediaDevices.getUserMedia({
      audio: { echoCancellation: true, noiseSuppression: true, autoGainControl: true },
    });
  } catch (error) {
    close(errorReason(error, "microphone_unavailable"));
    return null;
  }
  const connection = new RTCPeerConnection();
  peer = connection;
  for (const track of microphone.getAudioTracks()) connection.addTrack(track, microphone);
  const events = connection.createDataChannel("oai-events");
  events.onopen = () => AndroidLive.event("connected", "");
  events.onmessage = ({ data }) => {
    let message;
    try {
      message = JSON.parse(data);
    } catch {
      return;
    }
    if (message.type === "session.closed") close("server_ended");
    if (typeof message.delta !== "string") return;
    if (message.type === "session.input_transcript.delta") {
      heard = (heard + message.delta).slice(-1000);
      AndroidLive.event("heard", heard);
    } else if (message.type === "session.output_transcript.delta") {
      heard = "";
      said = (said + message.delta).slice(-1000);
      AndroidLive.event("said", said);
    }
  };
  connection.ontrack = ({ track }) => {
    speaker ??= document.createElement("audio");
    speaker.srcObject = new MediaStream([track]);
    void speaker.play().catch(() => close("provider_unavailable"));
  };
  connection.onconnectionstatechange = () => {
    if (peer === connection && connection.connectionState === "failed") close("provider_unavailable");
  };
  await connection.setLocalDescription(await connection.createOffer());
  await iceGathered(connection);
  if (!connection.localDescription?.sdp) throw new Error("No WebRTC offer");
  return connection.localDescription.sdp;
}

async function fishStarter(options) {
  const { AgentSession } = await import("./fish-agent-sdk.js");
  return AgentSession.start(options);
}

const starters = new Map([
  ["gemini", startGeminiLiveSession],
  ["elevenlabs", startElevenLabsLiveSession],
  ["fish", fishStarter],
]);

function errorReason(error, fallback = "provider_unavailable") {
  return error?.name === "NotAllowedError" || error?.code === "mic_permission_denied"
    ? "microphone_denied"
    : fallback;
}

globalThis.liveAudio = {
  async prepare(provider) {
    try {
      const offer = relayedProviders.has(provider) ? "" : await makeOffer();
      if (offer !== null) AndroidLive.event("offer", offer);
    } catch (error) {
      close(errorReason(error, "offer_failed"));
    }
  },
  async start(transport) {
    try {
      if (transport.type === "webrtc") {
        if (!peer || typeof transport.sdp !== "string") throw new Error("No WebRTC answer");
        await peer.setRemoteDescription({ type: "answer", sdp: transport.sdp });
        return;
      }
      stopPeer();
      if (call) return;
      const starter = starters.get(transport.type);
      if (!starter) throw new Error("Unsupported Live transport");
      const active = new FishCall(transport, {
        request(path, options) {
          if (path !== "/api/live/relay") throw new Error("Unknown relay route");
          return new Promise((resolve, reject) => {
            const id = ++nextRequest;
            pending.set(id, { resolve, reject });
            AndroidLive.relay(id, options.body);
          });
        },
        connected: () => AndroidLive.event("connected", ""),
        heard: (text) => AndroidLive.event("heard", text.slice(-1000)),
        said: (text) => AndroidLive.event("said", text.slice(-1000)),
        ended: close,
        now: () => Math.round(performance.now()),
      }, starter);
      call = active;
      await active.start();
    } catch (error) {
      close(errorReason(error));
    }
  },
  reply(id, body) {
    const waiter = pending.get(id);
    if (!waiter) return;
    pending.delete(id);
    if (body === null) {
      waiter.reject(new Error("Call relay unavailable"));
      return;
    }
    waiter.resolve(body);
    if (body.closed || body.commands?.some((command) => command.type === "close")) close("server_ended");
  },
  mute(muted) {
    microphone?.getAudioTracks().forEach((track) => { track.enabled = !muted; });
    call?.setMuted(muted);
  },
};

AndroidLive.event("ready", "");
