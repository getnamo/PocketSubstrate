import { Script } from 'node:vm';
import { envelope, limits } from './bundle.mjs';

import contract from '../../packages/studio/contract.json' with { type: 'json' };
const { schema, instructions } = contract;

export function packageApp(id, source) {
  const { name, description, capabilities, html, css, javascript, backend } = source;
  if (![name, description, html, css, javascript, backend].every(v => typeof v === 'string' && v.trim())
      || description.length > 1000 || /<script\b|\son\w+\s*=/i.test(html)
      || !/module\.exports\s*=/.test(backend) || Buffer.byteLength(backend) > limits.backend)
    throw Error('Invalid generated files');
  // Parse only. Never execute model code or resolve imports against the publisher filesystem.
  new Script(javascript);
  new Script('(function(module,exports,require){\n' + backend + '\n})');
  const manifest = { schemaVersion: 1, apiVersion: 1, id, name, description,
    frontend: 'web/index.html', backend: 'backend/main.cjs',
    capabilities: capabilities.map(({ name, reason, origins }) =>
      ({ name, reason: reason.trim(), ...(name === 'network' ? { origins } : {}) })) };
  const files = {
    'web/index.html': '<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><link rel="stylesheet" href="style.css"><script defer src="/__substrate.js"></script><script defer src="app.js"></script></head><body>' + html + '</body></html>',
    'web/style.css': css, 'web/app.js': javascript, 'backend/main.cjs': backend
  };
  for (const key of Object.keys(files)) {
    if (Buffer.byteLength(files[key]) > limits.file) throw Error('Oversized file');
    files[key] = Buffer.from(files[key]).toString('base64');
  }
  return envelope(manifest, files);
}

export async function generate({ prompt, previous, signal }, request = fetch) {
  const base = process.env.OPENAI_BASE_URL?.replace(/\/+$/, '');
  const key = base ? process.env.STUDIO_API_KEY : process.env.OPENAI_API_KEY;
  const input = JSON.stringify({ prompt, previous });
  const model = process.env.OPENAI_MODEL;
  const response = await request(base ? base + '/chat/completions' : 'https://api.openai.com/v1/responses', {
    method: 'POST', redirect: 'error', signal,
    headers: { ...(key && { Authorization: 'Bearer ' + key }), 'Content-Type': 'application/json' },
    body: JSON.stringify(base ? {
      model, messages: [{ role: 'system', content: instructions }, { role: 'user', content: input }],
      response_format: { type: 'json_schema', json_schema: { name: 'pocket_app', strict: true, schema } },
      max_tokens: 16000, chat_template_kwargs: { enable_thinking: false }
    } : { model, store: false, instructions, input, max_output_tokens: 16000,
      text: { format: { type: 'json_schema', name: 'pocket_app', strict: true, schema } } })
  });
  if (!response.ok) throw Error('OpenAI HTTP ' + response.status);
  const result = await response.json();
  if (base) {
    const choice = result.choices?.[0];
    if (choice?.finish_reason !== 'stop') throw Error('No completed app');
    return JSON.parse(choice.message.content);
  }
  const output = result.output?.find(item => item.type === 'message')?.content?.find(c => c.type === 'output_text');
  if (result.status !== 'completed' || !output) throw Error('No completed app');
  return JSON.parse(output.text);
}
