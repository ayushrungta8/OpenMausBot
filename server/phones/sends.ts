// The sends a paired phone made, by sendId: a turn whose request line carries one was asked from that phone.
export interface PhoneSends {
  note(sendId: string): void;
  has(sendId: string | undefined): boolean;
  noteChat(threadId: string, sendId: string, phoneKey: string): void;
  source(threadId: string, sendId: string): string | undefined;
}

function remember<K, V>(map: Map<K, V>, key: K, value: V, limit: number): void {
  map.delete(key);
  map.set(key, value);
  for (const oldest of map.keys()) {
    if (map.size <= limit) break;
    map.delete(oldest);
  }
}

export function createPhoneSends(limit = 500): PhoneSends {
  const ids = new Map<string, true>();
  const chats = new Map<string, string>();
  return {
    note: (sendId) => remember(ids, sendId, true, limit),
    has: (sendId) => sendId !== undefined && ids.has(sendId),
    noteChat: (threadId, sendId, phoneKey) => remember(chats, JSON.stringify([threadId, sendId]), phoneKey, limit),
    source: (threadId, sendId) => chats.get(JSON.stringify([threadId, sendId])),
  };
}
