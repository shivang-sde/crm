#!/usr/bin/env node
/* eslint-disable @typescript-eslint/no-require-imports */

const fs = require("fs");
const path = require("path");

const root = path.resolve(__dirname, "..");
const handoff = path.join(root, "src", "lib", "connect", "handoff.ts");
const nextConfig = path.join(root, "next.config.ts");
const dockerfile = path.join(root, "Dockerfile");
const compose = path.resolve(root, "..", "docker-compose.prod.yml");
const nextDir = path.join(root, ".next");

const failures = [];
const checks = [];
const notes = [];

function check(name, fn) {
  try {
    fn();
    checks.push(`  ok   ${name}`);
  } catch (error) {
    failures.push(`  FAIL ${name}\n       ${error.message}`);
  }
}

function read(file) {
  return fs.readFileSync(file, "utf8");
}

function assert(condition, message) {
  if (!condition) throw new Error(message);
}

function walk(dir, result = []) {
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) walk(full, result);
    else result.push(full);
  }
  return result;
}

check("CRM handoff uses the configured Connect origin", () => {
  const source = read(handoff);
  assert(
    source.includes("process.env.NEXT_PUBLIC_CONNECT_URL"),
    "handoff.ts does not read NEXT_PUBLIC_CONNECT_URL",
  );
  assert(
    source.includes('"https://meet.sellspark.in"'),
    "production Connect origin must be https://meet.sellspark.in",
  );
  assert(
    source.includes("`${CONNECT_URL}/api`"),
    "Connect API URL must derive from the single Connect origin",
  );
  assert(
    !source.includes("NEXT_PUBLIC_CONNECT_API_URL"),
    "use one connect origin variable, not a separate API URL variable",
  );
  assert(
    !source.includes("localhost:5190") && !source.includes("localhost:3200"),
    "production handoff source must not contain localhost Connect URLs",
  );
});

check("CRM development keeps its local Connect URL in dev config", () => {
  const config = read(nextConfig);
  assert(
    config.includes('process.env.NODE_ENV === "development"'),
    "development URL must be gated by NODE_ENV",
  );
  assert(
    config.includes('"http://localhost:5190"'),
    "development Connect URL is missing from Next.js development config",
  );
  assert(
    config.includes('"https://meet.sellspark.in"'),
    "production Connect URL is missing from Next.js config",
  );
});

check("signed handoff token is posted to the CRM exchange endpoint", () => {
  const source = read(handoff);
  assert(
    source.includes("`${CONNECT_API_URL}/connect/exchange-crm-handoff`"),
    "CRM exchange endpoint is missing",
  );
  assert(
    source.includes("{ token: handoff.token }"),
    "signed handoff token is not sent to Connect",
  );
  assert(
    source.includes("withCredentials: true"),
    "Connect cookies must be allowed on the exchange request",
  );
});

check("production image build receives the Connect origin", () => {
  const docker = read(dockerfile);
  assert(
    docker.includes("ARG NEXT_PUBLIC_CONNECT_URL=https://meet.sellspark.in"),
    "Dockerfile default Connect origin is missing",
  );
  assert(
    docker.includes("ENV NEXT_PUBLIC_CONNECT_URL=${NEXT_PUBLIC_CONNECT_URL}"),
    "Dockerfile does not pass Connect origin to next build",
  );
  const prodCompose = read(compose);
  assert(
    prodCompose.includes(
      "NEXT_PUBLIC_CONNECT_URL: ${NEXT_PUBLIC_CONNECT_URL:-https://meet.sellspark.in}",
    ),
    "production compose does not pass the Connect origin build arg",
  );
});

if (fs.existsSync(nextDir)) {
  check("production build contains no localhost Connect exchange URLs", () => {
    const files = walk(nextDir).filter((file) => {
      const relative = path.relative(nextDir, file).replace(/\\/g, "/");
      return relative.startsWith("static/") || relative.startsWith("server/");
    });
    const hits = [];
    for (const file of files) {
      const content = fs.readFileSync(file, "utf8");
      if (content.includes("localhost:5190") || content.includes("localhost:3200")) {
        hits.push(path.relative(nextDir, file));
      }
    }
    assert(hits.length === 0, `localhost Connect URL found in: ${hits.join(", ")}`);
  });
} else {
  notes.push("  note production build output not found; run npm run build before this check");
}

console.log("connect-handoff-contract-check:");
checks.forEach((line) => console.log(line));
notes.forEach((line) => console.log(line));
if (failures.length) {
  failures.forEach((line) => console.log(line));
  console.error(`\n${failures.length} connect handoff contract check(s) failed.`);
  process.exit(1);
}
console.log(`\n${checks.length} connect handoff contract checks passed.`);
