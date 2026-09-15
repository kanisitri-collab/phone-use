import assert from 'node:assert/strict';
import { mkdir, mkdtemp, readFile, rmdir, unlink, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { resolve } from 'node:path';
import { test } from 'node:test';
import { bindConnection, validateConnectionId } from '../scripts/bind-connection.mjs';

const validId = 'plugin_asdk_app_testconnection123';

async function fixture(t, extra = {}) {
  const dir = await mkdtemp(resolve(process.env.PHONE_USE_TEST_TMP ?? tmpdir(), 'phone-use-test-'));
  await mkdir(resolve(dir, '.codex-plugin'));
  const manifest = { name: 'phone-use', version: '0.1.0', extensions: { 'com.openai': { interface: { displayName: 'Phone Use' } } }, ...extra };
  await writeFile(resolve(dir, 'plugin.json'), JSON.stringify(manifest));
  await writeFile(resolve(dir, '.codex-plugin/plugin.json'), JSON.stringify({ name: 'phone-use', version: '0.1.0' }));
  t.after(async () => {
    for (const name of ['.app.json', 'plugin.json', '.codex-plugin/plugin.json']) {
      try { await unlink(resolve(dir, name)); } catch (error) { if (error.code !== 'ENOENT') throw error; }
    }
    await rmdir(resolve(dir, '.codex-plugin'));
    await rmdir(dir);
  });
  return dir;
}

test('rejects credentials, URLs, controls, and malformed connection IDs', () => {
  for (const invalid of [undefined, '', 'sk-example-secret', 'Bearer secret', 'https://example.com/mcp', 'plugin_asdk_app_123\n', 'plugin_asdk_app_']) {
    assert.throws(() => validateConnectionId(invalid));
  }
  assert.equal(validateConnectionId(validId), validId);
});

test('binds both manifests, preserves existing app data, and is repeatable', async (t) => {
  const dir = await fixture(t);
  await writeFile(resolve(dir, '.app.json'), JSON.stringify({ apps: { existing: { id: 'existing', required: false } } }));
  await bindConnection(dir, validId);
  await bindConnection(dir, validId);
  const apps = JSON.parse(await readFile(resolve(dir, '.app.json'), 'utf8'));
  const portable = JSON.parse(await readFile(resolve(dir, 'plugin.json'), 'utf8'));
  const compatibility = JSON.parse(await readFile(resolve(dir, '.codex-plugin/plugin.json'), 'utf8'));
  assert.equal(apps.apps['android-phone'].id, validId);
  assert.equal(apps.apps.existing.id, 'existing');
  assert.equal(portable.extensions['com.openai'].apps, './.app.json');
  assert.equal(compatibility.apps, './.app.json');
  assert.equal(portable.extensions['com.openai'].interface.displayName, 'Phone Use');
  await assert.rejects(bindConnection(dir, 'plugin_asdk_app_different123'));
  assert.equal(JSON.parse(await readFile(resolve(dir, '.app.json'), 'utf8')).apps['android-phone'].id, validId);
});

test('invalid input leaves an unbound package untouched', async (t) => {
  const dir = await fixture(t);
  const before = await readFile(resolve(dir, 'plugin.json'), 'utf8');
  await assert.rejects(bindConnection(dir, 'Bearer do-not-copy'));
  assert.equal(await readFile(resolve(dir, 'plugin.json'), 'utf8'), before);
  await assert.rejects(readFile(resolve(dir, '.app.json')), { code: 'ENOENT' });
});

test('malformed portable extension containers fail before creating a binding', async (t) => {
  for (const extensions of [[], null, 'invalid', { 'com.openai': [] }, { 'com.openai': null }, { 'com.openai': 7 }]) {
    const dir = await fixture(t, { extensions });
    const before = await readFile(resolve(dir, 'plugin.json'), 'utf8');
    await assert.rejects(bindConnection(dir, validId));
    assert.equal(await readFile(resolve(dir, 'plugin.json'), 'utf8'), before);
    await assert.rejects(readFile(resolve(dir, '.app.json')), { code: 'ENOENT' });
  }
});
