# OpenMausBot Hindsight integration

Build the server from `ayush/unified` for the integrated turn hooks. Set
`OMB_HINDSIGHT_MCP_URL` to the exact enabled Hindsight connector URL.
Automatic recall runs in direct owner chats on a self-hosted server. The
bot's main chat queues the person's message for retention after a successful
reply. Bot output, rooms, guest turns and routines stay outside this path.

The installer below is preserved for the split server entry in 0.1.186.

On a disposable copy of the package, run:

```sh
python3 scripts/local-patches/hindsight/install-hindsight-turns.py \
  /path/to/package/dist-server/server/index.js \
  scripts/local-patches/hindsight/hindsight-turns.mjs \
  /path/to/backup-directory
```

The patch uses the enabled `hindsight` connector in `mcpServers`. Set
`OMB_HINDSIGHT_MCP_URL` for the OpenMaus server to the connector's exact
loopback address in the form `http://127.0.0.1:<port>/mcp/<bank>/`.
The connector supplies the gateway bearer in its Authorization header.

The companion gateway requires Python with FastMCP, Starlette and Uvicorn.
Set `OMB_HINDSIGHT_BANK` to the same bank and provide two credential files
named `upstream-bearer` and `gateway-bearer` in `CREDENTIALS_DIRECTORY`.
It listens on loopback port 18889 and calls Hindsight on loopback port 18888.
Use a dedicated test bank to verify recall and retention before enabling it
for real conversations.
