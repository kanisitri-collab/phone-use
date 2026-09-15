import { spawn } from "node:child_process";
import { localEnv, root, wrangler } from "./local-env.mjs";

const args = process.argv.slice(2);
if (args[0] !== "types") throw new Error("This wrapper only generates local types. It does not deploy or provision resources.");
const child = spawn(process.execPath, [wrangler, ...args], { cwd: root, env: localEnv("types"), stdio: "inherit", windowsHide: true });
child.on("exit", (code) => { process.exitCode = code ?? 1; });
