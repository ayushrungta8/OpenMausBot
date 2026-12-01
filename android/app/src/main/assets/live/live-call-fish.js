// OpenMausBot desktop Live transport, ported from src/lib at 8f68dec392.
const FISH_DELEGATE_TOOL = "delegate";
const FISH_UPDATE_PREFIX = "[OpenMausBot]";
const DELEGATE_ANSWER_MS = 8e3;
const CLIENT_TOOL_TIMEOUT_MS = 12e3;
const MAX_EVENTS_PER_POST = 20;
const MAX_TEXT = 2e3;
const RETRY_MS = 1e3;
const MAX_POLL_FAILURES = 5;
class FishCall {
  transport;
  hooks;
  starter;
  startedAt;
  session = null;
  closed = false;
  outbox = [];
  /** How many events the relay has taken; a retried batch carries its first one's number, so none is applied twice. */
  delivered = 0;
  flushing = null;
  segmentStarts = /* @__PURE__ */ new Map();
  speakingSince = null;
  waiting = /* @__PURE__ */ new Map();
  constructor(transport, hooks, starter) {
    this.transport = transport;
    this.hooks = hooks;
    this.starter = starter;
    this.startedAt = hooks.now();
  }
  /** Joins the session; rejects as the starter does, e.g. with code `mic_permission_denied` or a NotAllowedError. */
  async start() {
    const session = await this.starter({
      sessionToken: this.transport.session,
      clientTools: { [FISH_DELEGATE_TOOL]: (_params, context) => this.delegate(context.callId) },
      clientToolTimeoutMs: CLIENT_TOOL_TIMEOUT_MS,
      callbacks: {
        onConnect: () => {
          this.relay({ type: "connected" });
          this.hooks.connected();
        },
        onDisconnect: ({ reason }) => {
          if (this.closed) return;
          this.relay({ type: "ended", reason: /^[a-z_]{0,40}$/.test(reason) ? reason : "" });
          this.hooks.ended(reason);
        },
        onModeChange: (mode) => this.onMode(mode),
        onUserTranscript: (event) => this.onTranscript(event),
        onAgentResponseDelta: (event) => this.hooks.said(event.text),
        onError: (error) => this.relay({ type: "error", code: /^[\w.-]{1,40}$/.test(error.code ?? "") ? error.code : "error" })
      }
    });
    if (this.closed) {
      void session.end().catch(() => void 0);
      return;
    }
    this.session = session;
    void this.pollLoop();
  }
  setMuted(muted) {
    void this.session?.setMicMuted(muted).catch(() => void 0);
  }
  /** Ends the provider's session and stops relaying. */
  close() {
    if (this.closed) return;
    this.closed = true;
    for (const resolve of this.waiting.values()) resolve(null);
    this.waiting.clear();
    const session = this.session;
    this.session = null;
    void session?.end().catch(() => void 0);
  }
  now() {
    return Math.max(0, this.hooks.now() - this.startedAt);
  }
  onTranscript(event) {
    if (!this.segmentStarts.has(event.segmentId)) this.segmentStarts.set(event.segmentId, this.now());
    this.hooks.heard(event.text);
    if (!event.final) return;
    const startMs = this.segmentStarts.get(event.segmentId);
    this.segmentStarts.delete(event.segmentId);
    const text = event.text.trim().slice(0, MAX_TEXT);
    if (text) this.relay({ type: "heard", text, startMs, endMs: Math.max(startMs, this.now()) });
  }
  onMode(mode) {
    if (mode === "speaking") {
      this.speakingSince ??= this.now();
      return;
    }
    if (this.speakingSince === null) return;
    this.relay({ type: "spoke", startMs: this.speakingSince, endMs: this.now() });
    this.speakingSince = null;
  }
  /** The harness reads the request from what it heard, never from the agent's arguments. */
  delegate(callId) {
    const id = callId.replace(/[^\w.:-]/g, "").slice(0, 120) || `d${this.hooks.now()}`;
    const answer = new Promise((resolve) => {
      const timer = setTimeout(() => {
        if (this.waiting.get(id) === done) this.waiting.delete(id);
        resolve(null);
      }, DELEGATE_ANSWER_MS);
      const done = (content) => {
        clearTimeout(timer);
        resolve(content);
      };
      this.waiting.set(id, done);
    });
    this.relay({ type: "delegate", id, atMs: this.now() });
    return answer.then((content) => content ?? "I am working on it; the result will follow as an update.");
  }
  relay(event) {
    if (this.closed) return;
    this.outbox.push(event);
    this.flushing ??= this.flush().finally(() => {
      this.flushing = null;
    });
  }
  async flush() {
    await Promise.resolve();
    while (this.outbox.length && !this.closed) {
      const events = this.outbox.slice(0, MAX_EVENTS_PER_POST);
      try {
        const answer = await this.post({ events, from: this.delivered });
        this.delivered += events.length;
        this.outbox.splice(0, events.length);
        this.apply(answer);
      } catch {
        await new Promise((resolve) => setTimeout(resolve, RETRY_MS));
      }
    }
  }
  async pollLoop() {
    let failures = 0;
    while (!this.closed) {
      try {
        const answer = await this.post({ wait: true });
        failures = 0;
        this.apply(answer);
        if (answer.closed) return;
      } catch {
        if (++failures >= MAX_POLL_FAILURES) {
          this.close();
          this.hooks.ended("relay_unavailable");
          return;
        }
        await new Promise((resolve) => setTimeout(resolve, RETRY_MS * failures));
      }
    }
  }
  post(body) {
    return this.hooks.request("/api/live/relay", {
      method: "POST",
      body: JSON.stringify({ sessionId: this.transport.session.session_id, token: this.transport.relayToken, ...body }),
      timeoutMs: 25e3
    });
  }
  apply(answer) {
    for (const command of answer.commands ?? []) {
      if (this.closed) return;
      if (command.type === "close") {
        this.close();
        return;
      }
      const waiter = command.delegationId ? this.waiting.get(command.delegationId) : void 0;
      if (waiter) {
        this.waiting.delete(command.delegationId);
        waiter(command.content);
        continue;
      }
      this.session?.sendUserMessage(`${FISH_UPDATE_PREFIX} ${command.content}`, { audio: command.kind !== "thinking" });
    }
  }
}
export {
  DELEGATE_ANSWER_MS,
  FISH_DELEGATE_TOOL,
  FISH_UPDATE_PREFIX,
  FishCall
};
