import test from 'node:test';
import assert from 'node:assert/strict';
import { generate, packageApp } from '../tools/publisher/generate.mjs';

const source = { name: 'Answer', description: 'Simple answer', html: '<output></output>',
  css: 'body{margin:0}', javascript: "substrate.backend.call('answer')",
  backend: 'module.exports = { answer: () => 42 }', capabilities: [] };

test('packaging fixes paths and identity, rejects invalid JS and never runs generated code', () => {
  const payload = packageApp('studio-test', { ...source, id: 'other', backend: 'throw Error(); module.exports = {}' });
  const body = JSON.parse(Buffer.from(payload.payload, 'base64'));
  assert.equal(body.manifest.id, 'studio-test');
  assert.match(Buffer.from(body.files['web/index.html'], 'base64').toString(), /__substrate\.js/);
  assert.throws(() => packageApp('studio-test', { ...source, javascript: 'let =' }));
  assert.throws(() => packageApp('studio-test', { ...source, html: '<script></script>' }));
});

test('LAN chat and hosted Responses use distinct credentials and structured source', async t => {
  const original = process.env;
  t.after(() => { process.env = original; });
  process.env = { OPENAI_API_KEY: 'hosted', OPENAI_MODEL: 'test' };
  for (const lan of [false, true]) {
    if (lan) process.env.OPENAI_BASE_URL = 'http://example.test/v1/';
    const result = await generate({ prompt: 'edit', previous: source }, async (url, options) => {
      const body = JSON.parse(options.body);
      assert.equal(options.headers.Authorization, lan ? undefined : 'Bearer hosted');
      assert.equal(url, lan ? 'http://example.test/v1/chat/completions' : 'https://api.openai.com/v1/responses');
      assert.deepEqual(JSON.parse(lan ? body.messages[1].content : body.input).previous, source);
      const text = JSON.stringify(source);
      return Response.json(lan ? { choices: [{ finish_reason: 'stop', message: { content: text } }] }
        : { status: 'completed', output: [{ type: 'message', content: [{ type: 'output_text', text }] }] });
    });
    assert.deepEqual(result, source);
  }
});
