// OpenMausBot desktop Live transport, ported from src/lib at 8f68dec392.
import { browserGeminiAudio } from "./live-call-gemini-audio.js";
import { FISH_UPDATE_PREFIX } from "./live-call-fish.js";
const MIC_MIME = "audio/pcm;rate=16000";
const MAX_RECONNECTS = 12;
const HEARD_QUIET_MS = 400;
const HEARD_WAIT_MS = 2e3;
const browserDeps = {
  openSocket: (url) => new WebSocket(url),
  audio: browserGeminiAudio
};
function geminiSessionStarter(deps = browserDeps) {
  return (options) => new GeminiLiveSession(options, deps).start();
}
const startGeminiLiveSession = geminiSessionStarter();
function decodeBase64(data) {
  const bytes = Uint8Array.from(atob(data), (c) => c.charCodeAt(0));
  return bytes.buffer;
}
function encodeBase64(buffer) {
  const bytes = new Uint8Array(buffer);
  let text = "";
  for (let i = 0; i < bytes.length; i += 32768) text += String.fromCharCode(...bytes.subarray(i, i + 32768));
  return btoa(text);
}
class GeminiLiveSession {
  options;
  deps;
  socket = null;
  audio = null;
  ready = false;
  ended = false;
  muted = false;
  handle = null;
  reconnects = 0;
  wentAway = false;
  /** The connection now being resumed was ended by Gemini, e.g. at the call's time limit. */
  resumingAfterGoAway = false;
  /** A connection is set up and can take messages. */
  linked = false;
  /** Tool answers and the bot's words, in order, held while there is no connection or, for words, while the agent speaks:
   * client content interrupts what Gemini is saying. */
  outbox = [];
  /** Tool calls made since the last resumption handle: a session resumed with that handle has never seen them. */
  callsAfterHandle = /* @__PURE__ */ new Set();
  /** Tool calls the session on the current connection does not know; their answers go to Gemini as the bot's words. */
  unknownCalls = /* @__PURE__ */ new Set();
  segment = 0;
  heard = "";
  /** What the agent has said this turn: the caption shows the whole turn, Gemini sends it in pieces. */
  said = "";
  speaking = false;
  turnDone = false;
  /** What the person said has been captioned as final, and no tool call has gone with it yet. */
  heardThisTurn = false;
  /** Tool calls waiting for what the person said, so the harness gets the request before the delegation. */
  heldCalls = [];
  heldQuiet = null;
  heldLimit = null;
  /** Calls Gemini cancelled, e.g. when the person talked over the agent: they do not run, or their answer is not sent. */
  cancelledCalls = /* @__PURE__ */ new Set();
  constructor(options, deps) {
    this.options = options;
    this.deps = deps;
  }
  /** Resolves once Gemini has taken the setup and the microphone is open. */
  start() {
    return new Promise((resolve, reject) => {
      this.connect(async () => {
        try {
          this.audio = this.deps.audio();
          this.audio.onIdle = () => this.playbackIdle();
          await this.audio.startMic((pcm) => this.sendAudio(pcm));
        } catch (error) {
          this.shut();
          return reject(error);
        }
        if (this.ended) return resolve(this);
        this.ready = true;
        this.options.callbacks.onConnect({ sessionId: this.options.sessionToken.session_id });
        resolve(this);
      }, (code) => reject(Object.assign(new Error("Gemini closed the call before it started."), { code: `gemini_${code}` })));
    });
  }
  sendUserMessage(text, options) {
    this.post({ clientContent: { turns: [{ role: "user", parts: [{ text }] }], turnComplete: options?.audio !== false } });
  }
  async setMicMuted(muted) {
    if (muted && !this.muted) this.send({ realtimeInput: { audioStreamEnd: true } });
    if (!muted && this.muted) this.audio?.dropMic();
    this.muted = muted;
  }
  async end() {
    this.ended = true;
    this.shut();
  }
  shut() {
    this.clearHeldTimers();
    const socket = this.socket;
    this.socket = null;
    if (socket) {
      socket.onclose = null;
      socket.close(1e3);
    }
    this.audio?.close();
    this.audio = null;
  }
  connect(onSetup, onEarlyClose) {
    const session = this.options.sessionToken;
    const socket = this.deps.openSocket(`${session.ws_url}?access_token=${encodeURIComponent(session.token)}`);
    socket.binaryType = "arraybuffer";
    this.socket = socket;
    let setUp = false;
    socket.onopen = () => {
      socket.send(JSON.stringify({ setup: { model: session.model, sessionResumption: this.handle ? { handle: this.handle } : {} } }));
    };
    socket.onmessage = (event) => {
      const message = this.parse(event.data);
      if (!message) return;
      if (message.setupComplete !== void 0 && !setUp) {
        setUp = true;
        this.linked = true;
        onSetup();
        this.flush();
        return;
      }
      this.onMessage(message);
    };
    socket.onerror = () => void 0;
    socket.onclose = (event) => {
      if (this.socket !== socket) return;
      this.socket = null;
      this.linked = false;
      if (setUp) return this.lost(true);
      if (this.ready) return this.lost(false);
      this.shut();
      onEarlyClose(event.code);
    };
  }
  /** A connection Gemini ended goes on over a new one while the session can be resumed. */
  lost(resumable) {
    if (this.ended) return;
    if (resumable && this.handle && this.reconnects < MAX_RECONNECTS) {
      this.reconnects += 1;
      this.resumingAfterGoAway = this.wentAway;
      this.wentAway = false;
      this.forgetCallsAfterHandle();
      this.connect(() => void 0, () => void 0);
      return;
    }
    const reason = this.wentAway || !resumable && this.resumingAfterGoAway ? "conversation_timeout" : "connection_lost";
    this.ended = true;
    this.shut();
    this.options.callbacks.onDisconnect({ reason });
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
    const content = message.serverContent;
    if (content) {
      const heard = content.inputTranscription?.text;
      if (heard) {
        this.heard += heard;
        this.options.callbacks.onUserTranscript({ segmentId: `s${this.segment}`, text: this.heard, final: false });
        if (this.heldCalls.length) this.releaseWhenQuiet();
      }
      for (const part of content.modelTurn?.parts ?? []) {
        if (!part.inlineData?.data || !part.inlineData.mimeType?.startsWith("audio/")) continue;
        this.finishHeardUnlessHeld();
        this.turnDone = false;
        this.audio?.play(decodeBase64(part.inlineData.data));
        if (!this.speaking) {
          this.speaking = true;
          this.options.callbacks.onModeChange("speaking");
        }
      }
      const said = content.outputTranscription?.text;
      if (said) {
        this.finishHeardUnlessHeld();
        this.said += said;
        this.options.callbacks.onAgentResponseDelta({ segmentId: `a${this.segment}`, text: this.said });
      }
      if (content.interrupted || content.turnComplete) this.said = "";
      if (content.interrupted) {
        this.heardThisTurn = false;
        this.audio?.flush();
        this.turnDone = true;
        this.playbackIdle();
      }
      if (content.turnComplete) {
        this.finishHeardUnlessHeld();
        this.heardThisTurn = false;
        this.turnDone = true;
        if (this.audio?.idle() !== false) this.playbackIdle();
      }
    }
    const cancelled = message.toolCallCancellation?.ids ?? [];
    if (cancelled.length) this.cancelCalls(cancelled);
    const calls = message.toolCall?.functionCalls ?? [];
    if (calls.length) this.onToolCalls(calls);
    if (message.goAway !== void 0) this.wentAway = true;
    const update = message.sessionResumptionUpdate;
    if (update?.resumable && typeof update.newHandle === "string" && update.newHandle) {
      this.handle = update.newHandle;
      this.callsAfterHandle.clear();
    }
  }
  finishHeard() {
    if (!this.heard) return;
    const text = this.heard;
    this.heard = "";
    this.options.callbacks.onUserTranscript({ segmentId: `s${this.segment}`, text, final: true });
    this.segment += 1;
    this.heardThisTurn = true;
  }
  /** The agent answering ends what the person said, but not while a tool call waits for it: the person's words can still
   * come after the agent's (Gemini sends the two in no fixed order), and the call goes with all of them. */
  finishHeardUnlessHeld() {
    if (!this.heldCalls.length) this.finishHeard();
  }
  playbackIdle() {
    if (!this.speaking || !this.turnDone) return;
    this.speaking = false;
    this.options.callbacks.onModeChange("listening");
    this.flush();
  }
  onToolCalls(calls) {
    for (const call of calls) this.callsAfterHandle.add(call.id ?? "");
    this.heldCalls.push(...calls);
    if (this.heard || this.heardThisTurn) this.releaseWhenQuiet();
    this.heldLimit ??= setTimeout(() => this.releaseCalls(), HEARD_WAIT_MS);
  }
  cancelCalls(ids) {
    for (const id of ids) {
      this.cancelledCalls.add(id);
      this.callsAfterHandle.delete(id);
    }
    this.heldCalls = this.heldCalls.filter((call) => !this.cancelledCalls.has(call.id ?? ""));
    if (!this.heldCalls.length) this.clearHeldTimers();
  }
  releaseWhenQuiet() {
    if (this.heldQuiet) clearTimeout(this.heldQuiet);
    this.heldQuiet = setTimeout(() => this.releaseCalls(), HEARD_QUIET_MS);
  }
  releaseCalls() {
    if (!this.heldCalls.length) return;
    const calls = this.heldCalls;
    this.heldCalls = [];
    this.clearHeldTimers();
    this.finishHeard();
    this.heardThisTurn = false;
    calls.forEach((call) => this.runToolCall(call));
  }
  clearHeldTimers() {
    if (this.heldQuiet) clearTimeout(this.heldQuiet);
    if (this.heldLimit) clearTimeout(this.heldLimit);
    this.heldQuiet = null;
    this.heldLimit = null;
  }
  runToolCall(call) {
    if (this.ended) return;
    const id = call.id ?? "";
    const name = call.name ?? "";
    const tool = this.options.clientTools[name];
    const answer = tool ? tool(call.args ?? {}, { callId: id }) : Promise.resolve(`There is no tool named ${name}.`);
    void answer.then((result) => {
      if (this.cancelledCalls.has(id)) return;
      const text = String(result);
      this.post({ toolResponse: { functionResponses: [{ id, name, response: { result: text, scheduling: "WHEN_IDLE" } }] }, callId: id, text });
    }, () => void 0);
  }
  /** On resuming with a handle older than some tool calls, their answers reach Gemini as the bot's words instead. */
  forgetCallsAfterHandle() {
    for (const id of this.callsAfterHandle) this.unknownCalls.add(id);
    this.callsAfterHandle.clear();
    this.outbox = this.outbox.map((message) => this.forKnownCall(message));
  }
  forKnownCall(message) {
    if (!("toolResponse" in message) || !this.unknownCalls.has(message.callId)) return message;
    return { clientContent: { turns: [{ role: "user", parts: [{ text: `${FISH_UPDATE_PREFIX} ${message.text}` }] }], turnComplete: true } };
  }
  sendAudio(pcm) {
    if (!this.ready || this.muted) return;
    this.send({ realtimeInput: { audio: { mimeType: MIC_MIME, data: encodeBase64(pcm) } } });
  }
  /** Sent now, or kept for the next connection and, for the bot's words, for when the agent stops speaking. */
  post(message) {
    if (this.ended) return;
    this.outbox.push(this.forKnownCall(message));
    this.flush();
  }
  flush() {
    while (this.linked && this.socket?.readyState === 1 && this.outbox.length && !(this.speaking && "clientContent" in this.outbox[0])) {
      const message = this.outbox.shift();
      this.send("toolResponse" in message ? { toolResponse: message.toolResponse } : message);
    }
  }
  send(message) {
    if (this.ended || !this.linked || this.socket?.readyState !== 1) return;
    this.socket.send(JSON.stringify(message));
  }
}
export {
  decodeBase64,
  encodeBase64,
  geminiSessionStarter,
  startGeminiLiveSession
};
