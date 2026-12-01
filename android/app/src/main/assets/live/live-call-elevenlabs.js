// OpenMausBot desktop Live transport, ported from src/lib at 8f68dec392.
import { browserGeminiAudio } from "./live-call-gemini-audio.js";
import { decodeBase64, encodeBase64 } from "./live-call-gemini.js";
const DEFAULT_RATE = 16e3;
const TURN_END_WAIT_MS = 3e3;
const browserDeps = {
  openSocket: (url) => new WebSocket(url),
  audio: browserGeminiAudio
};
function elevenLabsSessionStarter(deps = browserDeps) {
  return (options) => new ElevenLabsLiveSession(options, deps).start();
}
const startElevenLabsLiveSession = elevenLabsSessionStarter();
function elevenLabsPlaybackRate(format) {
  const rate = Number(/^pcm_(\d{4,6})$/.exec(format ?? "")?.[1]);
  return rate >= 8e3 && rate <= 48e3 ? rate : DEFAULT_RATE;
}
class ElevenLabsLiveSession {
  options;
  deps;
  socket = null;
  audio = null;
  ready = false;
  ended = false;
  muted = false;
  /** Tool answers and the bot's words, in order; a user message interrupts the agent, so it waits while the agent speaks. */
  outbox = [];
  segment = 0;
  speaking = false;
  idleTimer = null;
  /** Audio came after the last `agent_response_complete`: the agent's turn goes on through a pause in its audio. */
  answering = false;
  /** The caption of the agent's latest answer. */
  answerSegment = "";
  /** Audio of an interrupted answer still on its way is not played. */
  interruptedAt = -1;
  constructor(options, deps) {
    this.options = options;
    this.deps = deps;
  }
  /** Resolves once ElevenLabs has started the conversation and the microphone is open. */
  start() {
    return new Promise((resolve, reject) => {
      const session = this.options.sessionToken;
      const socket = this.deps.openSocket(session.signed_url);
      socket.binaryType = "arraybuffer";
      this.socket = socket;
      let started = false;
      socket.onopen = () => {
        socket.send(JSON.stringify({
          type: "conversation_initiation_client_data",
          conversation_config_override: { agent: { prompt: { prompt: session.instructions } }, ...session.voice_id ? { tts: { voice_id: session.voice_id } } : {} }
        }));
      };
      socket.onmessage = (event) => {
        const message = this.parse(event.data);
        if (!message) return;
        if (message.type === "conversation_initiation_metadata" && !started) {
          started = true;
          void this.open(elevenLabsPlaybackRate(message.conversation_initiation_metadata_event?.agent_output_audio_format), resolve, reject);
          return;
        }
        this.onMessage(message);
      };
      socket.onerror = () => void 0;
      socket.onclose = (event) => {
        if (this.socket !== socket) return;
        this.socket = null;
        if (this.ready) return this.lost();
        this.shut();
        reject(Object.assign(new Error("ElevenLabs closed the call before it started."), { code: `elevenlabs_${event.code}` }));
      };
    });
  }
  async open(rate, resolve, reject) {
    try {
      this.audio = this.deps.audio(rate);
      this.audio.onIdle = () => this.playbackPaused();
      await this.audio.startMic((pcm) => this.sendAudio(pcm));
    } catch (error) {
      this.shut();
      return reject(error);
    }
    if (this.ended) return resolve(this);
    if (!this.socket) {
      this.shut();
      return reject(Object.assign(new Error("ElevenLabs closed the call before it started."), { code: "elevenlabs_closed" }));
    }
    this.ready = true;
    this.options.callbacks.onConnect({ sessionId: this.options.sessionToken.session_id });
    resolve(this);
    this.flush();
  }
  sendUserMessage(text, options) {
    this.post(options?.audio === false ? { type: "contextual_update", text } : { type: "user_message", text });
  }
  async setMicMuted(muted) {
    if (!muted && this.muted) this.audio?.dropMic();
    this.muted = muted;
  }
  async end() {
    this.ended = true;
    this.shut();
  }
  shut() {
    const socket = this.socket;
    this.socket = null;
    if (socket) {
      socket.onclose = null;
      socket.close(1e3);
    }
    this.clearIdleTimer();
    this.audio?.close();
    this.audio = null;
  }
  /** ElevenLabs ended the conversation or the connection dropped: the call cannot go on over a new one. */
  lost() {
    if (this.ended) return;
    this.ended = true;
    this.shut();
    this.options.callbacks.onDisconnect({ reason: "connection_lost" });
  }
  parse(data) {
    try {
      const text = typeof data === "string" ? data : new TextDecoder().decode(data);
      const message = JSON.parse(text);
      return message && typeof message === "object" ? message : null;
    } catch {
      return null;
    }
  }
  onMessage(message) {
    switch (message.type) {
      case "ping":
        return this.send({ type: "pong", event_id: message.ping_event?.event_id });
      case "audio": {
        const data = message.audio_event?.audio_base_64;
        const id = message.audio_event?.event_id;
        if (!data || !this.audio || id !== void 0 && id <= this.interruptedAt) return;
        this.clearIdleTimer();
        this.answering = true;
        this.audio.play(decodeBase64(data));
        if (!this.speaking) {
          this.speaking = true;
          this.options.callbacks.onModeChange("speaking");
        }
        return;
      }
      case "user_transcript": {
        const text = message.user_transcription_event?.user_transcript?.trim();
        if (!text) return;
        this.options.callbacks.onUserTranscript({ segmentId: `s${this.segment}`, text, final: true });
        this.segment += 1;
        return;
      }
      case "agent_response": {
        const text = message.agent_response_event?.agent_response?.trim();
        if (!text) return;
        this.answerSegment = `a${this.segment}`;
        this.options.callbacks.onAgentResponseDelta({ segmentId: this.answerSegment, text });
        return;
      }
      case "agent_response_correction": {
        const text = message.agent_response_correction_event?.corrected_agent_response?.trim();
        if (text && this.answerSegment) this.options.callbacks.onAgentResponseDelta({ segmentId: this.answerSegment, text });
        return;
      }
      case "agent_response_complete":
        this.answering = false;
        if (this.audio?.idle() !== false) this.playbackPaused();
        return;
      case "interruption":
        this.interruptedAt = message.interruption_event?.event_id ?? this.interruptedAt;
        this.answering = false;
        this.clearIdleTimer();
        this.audio?.flush();
        return this.playbackIdle();
      case "client_tool_call":
        return this.onToolCall(message.client_tool_call ?? {});
    }
  }
  playbackPaused() {
    this.clearIdleTimer();
    if (!this.answering) return this.playbackIdle();
    this.idleTimer = setTimeout(() => {
      this.idleTimer = null;
      this.playbackIdle();
    }, TURN_END_WAIT_MS);
  }
  clearIdleTimer() {
    if (this.idleTimer) clearTimeout(this.idleTimer);
    this.idleTimer = null;
  }
  playbackIdle() {
    if (!this.speaking) return;
    this.speaking = false;
    this.options.callbacks.onModeChange("listening");
    this.flush();
  }
  onToolCall(call) {
    const id = call.tool_call_id ?? "";
    const name = call.tool_name ?? "";
    const tool = this.options.clientTools[name];
    const answer = tool ? tool(call.parameters ?? {}, { callId: id }) : Promise.resolve(`There is no tool named ${name}.`);
    void answer.then((result) => {
      this.post({ type: "client_tool_result", tool_call_id: id, result: String(result), is_error: !tool });
    }, () => {
      this.post({ type: "client_tool_result", tool_call_id: id, result: "The request failed.", is_error: true });
    });
  }
  sendAudio(pcm) {
    if (!this.ready || this.muted) return;
    this.send({ user_audio_chunk: encodeBase64(pcm) });
  }
  /** Sent now, or kept until the conversation has started and, for a user message, until the agent stops speaking. */
  post(message) {
    if (this.ended) return;
    this.outbox.push(message);
    this.flush();
  }
  flush() {
    while (this.ready && this.socket?.readyState === 1 && this.outbox.length && !(this.speaking && this.outbox[0].type === "user_message")) {
      this.send(this.outbox.shift());
    }
  }
  send(message) {
    if (this.ended || this.socket?.readyState !== 1) return;
    this.socket.send(JSON.stringify(message));
  }
}
export {
  elevenLabsPlaybackRate,
  elevenLabsSessionStarter,
  startElevenLabsLiveSession
};
