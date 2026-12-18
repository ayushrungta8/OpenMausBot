export const CLIENT_ALLOW_PHONE_AGENDA = [
  // The phone's Tasks agenda: the handler checks bot visibility and role and keeps each app's connected-scope restrictions.
  { methods: ["GET"], path: /^\/api\/bots\/[\w-]+\/agenda$/ },
  { methods: ["POST"], path: /^\/api\/bots\/[\w-]+\/agenda\/events$/ },
  { methods: ["PATCH"], path: /^\/api\/bots\/[\w-]+\/agenda\/events\/[^/]+$/ },
  { methods: ["POST"], path: /^\/api\/bots\/[\w-]+\/agenda\/tasks$/ },
  { methods: ["PATCH"], path: /^\/api\/bots\/[\w-]+\/agenda\/tasks\/[^/]+$/ },
  // The phone's own Tasks agenda, independent of any bot: the handler serves only the authenticated person's own connections.
  { methods: ["GET"], path: /^\/api\/agenda$/ },
  { methods: ["POST"], path: /^\/api\/agenda\/events$/ },
  { methods: ["PATCH"], path: /^\/api\/agenda\/events\/[^/]+$/ },
  { methods: ["POST"], path: /^\/api\/agenda\/tasks$/ },
  { methods: ["PATCH"], path: /^\/api\/agenda\/tasks\/[^/]+$/ },
] as const;
