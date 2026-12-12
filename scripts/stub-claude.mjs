// A stand-in for the Claude Messages API, for checking "better scan" (POST /api/scan) end to end without a key or spend.
// It answers every POST /v1/messages with a fixed list (the whiteboard fixture's items, or the JSON file given) and
// logs what it was sent. Run it, then start the server against it:
//   node scripts/stub-claude.mjs [port] [answer.json]
//   ANTHROPIC_BASE_URL=http://127.0.0.1:4010 ANTHROPIC_API_KEY=stub npm run dev:server
// The items are canned: this proves the wiring (app, server, request shape), never what the model would read.
import { readFileSync } from 'node:fs';
import { createServer } from 'node:http';

const port = Number(process.argv[2] ?? 4010);
const items = process.argv[3]
  ? JSON.parse(readFileSync(process.argv[3], 'utf8')).items
  : [
      ['rodzynki', 1], ['MĄKA', 1], ['OLEJ', 1], ['JAJKA', 2], ['MASŁO', 1],
      ['CUKIER', 1], ['CYTRYNY', 1], ['POMIDORY', 1], ['CEBULA', 1],
    ].map(([name, quantity]) => ({ name, quantity }));

createServer((req, res) => {
  let body = '';
  req.on('data', chunk => (body += chunk));
  req.on('end', () => {
    if (req.method !== 'POST' || !req.url?.startsWith('/v1/messages')) {
      res.writeHead(404).end();
      return;
    }
    const request = JSON.parse(body);
    const image = request.messages?.[0]?.content?.find(block => block.type === 'image');
    console.log(`${new Date().toISOString()} ${request.model} ${image?.source?.media_type} ${Math.round((image?.source?.data?.length ?? 0) * 0.75 / 1024)} KB, schema: ${request.output_config?.format?.type}`);
    res.setHeader('content-type', 'application/json');
    res.end(JSON.stringify({
      id: 'msg_stub', type: 'message', role: 'assistant', model: request.model, stop_reason: 'end_turn', stop_sequence: null,
      content: [{ type: 'text', text: JSON.stringify({ items }) }],
      usage: { input_tokens: 0, output_tokens: 0 },
    }));
  });
}).listen(port, '127.0.0.1', () => console.log(`stub Claude API on http://127.0.0.1:${port}`));
