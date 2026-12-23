// What failed in the conformance tests, and why, a line each.
//   node failed-checks.mjs <folder with the results>
import { readdirSync, readFileSync } from "node:fs";
import { join } from "node:path";

for (const file of readdirSync(process.argv[2], { recursive: true }).sort()) {
  if (!file.endsWith("checks.json")) continue;
  for (const check of JSON.parse(readFileSync(join(process.argv[2], file), "utf8"))) {
    if (check.status !== "FAILURE" && check.status !== "WARNING") continue;
    const why = `${check.errorMessage ?? ""} ${JSON.stringify(check.details ?? {})}`.slice(0, 600);
    console.log(`${check.status} ${file.split(/[\\/]/)[0]} / ${check.id}: ${why}`);
  }
}
