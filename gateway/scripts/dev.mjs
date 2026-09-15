import { spawn } from "node:child_process";
import { localEnv, root, wrangler } from "./local-env.mjs";

const child = spawn(process.execPath, [wrangler, "dev", "--local", "--persist-to", ".local/dev-state", "--show-interactive-dev-session=false"], { cwd: root, env: localEnv("dev"), stdio: "inherit", windowsHide: true });
child.on("exit", (code) => { process.exitCode = code ?? 1; });
for (const signal of ["SIGINT", "SIGTERM"]) process.on(signal, () => child.kill(signal));
