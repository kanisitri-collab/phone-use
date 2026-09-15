import { readFile, writeFile } from 'node:fs/promises';
import { resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const pluginRoot = fileURLToPath(new URL('../', import.meta.url));

const isObject = (value) => value !== null && typeof value === 'object' && !Array.isArray(value);

export function validateConnectionId(value) {
  if (typeof value !== 'string' || !/^plugin_asdk_app_?[A-Za-z0-9][A-Za-z0-9_-]{3,127}$/.test(value)) {
    throw new Error('Provide the registered plugin_asdk_app ID from ChatGPT, not a URL, token, or password.');
  }
  return value;
}

export async function bindConnection(root, connectionId) {
  const id = validateConnectionId(connectionId);
  const portablePath = resolve(root, 'plugin.json');
  const compatibilityPath = resolve(root, '.codex-plugin/plugin.json');
  const [portableText, compatibilityText] = await Promise.all([
    readFile(portablePath, 'utf8'),
    readFile(compatibilityPath, 'utf8'),
  ]);
  const portable = JSON.parse(portableText);
  const compatibility = JSON.parse(compatibilityText);
  if (!isObject(portable) || !isObject(compatibility) || portable.name !== 'phone-use' || compatibility.name !== 'phone-use') {
    throw new Error('Both manifests must identify the phone-use plugin.');
  }
  if (portable.extensions !== undefined && !isObject(portable.extensions)) {
    throw new Error('The portable manifest extensions must be an object.');
  }
  if (portable.extensions?.['com.openai'] !== undefined && !isObject(portable.extensions['com.openai'])) {
    throw new Error('The com.openai extension must be an object.');
  }
  const appsPath = resolve(root, '.app.json');
  let apps = { apps: {} };
  try {
    apps = JSON.parse(await readFile(appsPath, 'utf8'));
  } catch (error) {
    if (error.code !== 'ENOENT') throw error;
  }
  if (!isObject(apps) || !isObject(apps.apps)) {
    throw new Error('The existing .app.json must contain an apps object.');
  }
  const existing = apps.apps['android-phone'];
  if (existing !== undefined && !isObject(existing)) {
    throw new Error('The existing Android connection must be an object.');
  }
  if (existing && existing.id !== id) {
    throw new Error('A different Android connection is already bound. Review .app.json before replacing it.');
  }
  apps.apps['android-phone'] = { ...existing, id, required: true };
  portable.extensions ??= {};
  portable.extensions['com.openai'] ??= {};
  portable.extensions['com.openai'].apps = './.app.json';
  compatibility.apps = './.app.json';
  const json = (value) => `${JSON.stringify(value, null, 2)}\n`;
  // Validate all inputs before writing. Repeating the same binding is safe.
  await writeFile(appsPath, json(apps));
  await writeFile(portablePath, json(portable));
  await writeFile(compatibilityPath, json(compatibility));
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  try {
    if (process.argv.length !== 3) throw new Error('Usage: node scripts/bind-connection.mjs <registered-plugin-id>');
    await bindConnection(pluginRoot, process.argv[2]);
    process.stdout.write('Registered connection bound. No account settings were changed and nothing was published.\n');
  } catch (error) {
    process.stderr.write(`${error.message}\n`);
    process.exitCode = 1;
  }
}
