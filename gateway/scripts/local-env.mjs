import { mkdirSync } from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

export const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");
export function localEnv(logName = "wrangler") {
  const directory = path.join(root, ".local");
  for (const name of ["logs", "config", "cache"]) mkdirSync(path.join(directory, name), { recursive: true });
  return { ...process.env, WRANGLER_SEND_METRICS: "false", WRANGLER_LOG_PATH: path.join(directory, "logs", `${logName}.log`), XDG_CONFIG_HOME: path.join(directory, "config"), npm_config_cache: path.join(directory, "cache") };
}
export const wrangler = path.join(root, "node_modules", "wrangler", "bin", "wrangler.js");
