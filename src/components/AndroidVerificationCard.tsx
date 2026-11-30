import { useEffect, useState, type FormEvent } from "react";
import { api, type Message } from "@/state/store";

export function AndroidVerificationCard({ botId, threadId, message }: {
  botId: string;
  threadId: string;
  message: Message;
}) {
  const request = message.androidVerification!;
  const [code, setCode] = useState("");
  const [sending, setSending] = useState(false);
  const [error, setError] = useState("");
  const [expired, setExpired] = useState(request.expiresAt <= Date.now());
  const [received, setReceived] = useState(false);
  useEffect(() => {
    const timer = setTimeout(() => {
      setCode("");
      setExpired(true);
    }, Math.max(0, request.expiresAt - Date.now()));
    return () => clearTimeout(timer);
  }, [request.expiresAt]);

  async function submit(event: FormEvent) {
    event.preventDefault();
    if (sending || expired || !/^[0-9]{4,8}$/.test(code)) return;
    setSending(true);
    setError("");
    try {
      await api(`/api/bots/${encodeURIComponent(botId)}/android-verification/${encodeURIComponent(message.id)}`, {
        method: "POST",
        body: JSON.stringify({ threadId, code }),
      });
      setReceived(true);
    } catch {
      setError("Could not send the code. If the request expired, ask your bot for a new one.");
    } finally {
      setCode("");
      setSending(false);
    }
  }

  return (
    <div className="max-w-md space-y-2 rounded-2xl border border-hairline bg-card p-4 text-sm">
      <div className="font-semibold">Android verification code</div>
      <div className="break-all text-ink-secondary">{request.packageName}</div>
      {received || request.status === "received" ? (
        <div role="status">Code received. Your bot is continuing.</div>
      ) : expired || request.status === "closed" ? (
        <div role="status">This request is closed.</div>
      ) : (
        <form onSubmit={submit} className="space-y-2">
          <label className="block">
            <span className="sr-only">SMS verification code</span>
            <input type="password" inputMode="numeric" autoComplete="one-time-code" maxLength={8}
              value={code} onChange={(event) => setCode(event.target.value.replace(/[^0-9]/g, ""))}
              className="w-full rounded-lg border border-hairline bg-control px-3 py-2" placeholder="Code from SMS" />
          </label>
          <button type="submit" disabled={sending || code.length < 4}
            className="rounded-lg bg-accent px-3 py-2 text-accent-ink disabled:opacity-50">
            {sending ? "Sending…" : "Continue"}
          </button>
          {error && <div role="alert">{error}</div>}
        </form>
      )}
    </div>
  );
}
