import { spawnSync } from "node:child_process";
import { existsSync } from "node:fs";
import { fileURLToPath } from "node:url";

const app = fileURLToPath(new URL("../", import.meta.url));
const root = fileURLToPath(new URL("../../../", import.meta.url));
const windows = process.platform === "win32";

function run(file, args, cwd) {
  const result = spawnSync(file, args, { cwd, stdio: "inherit", shell: windows });
  if (result.error) throw result.error;
  if (result.status !== 0) process.exit(result.status ?? 1);
}

run("npm", ["run", "build"], app);
if (!existsSync(new URL("../dist/index.html", import.meta.url))) throw new Error("H5 bundle is missing");
run(windows ? "mvnw.cmd" : "sh", windows ? ["-Ph5-web", "clean", "verify"] : ["./mvnw", "-Ph5-web", "clean", "verify"], root);
