import fs from "node:fs";
import path from "node:path";

let loadedLocal = false;

export function ensureLocalEnvLoaded(): void {
  if (loadedLocal) return;
  loadedLocal = true;
  if (process.env.VERCEL === "1") return;

  const candidates = [
    path.resolve(process.cwd(), ".env.local"),
    path.resolve(process.cwd(), "..", ".env.local"),
    path.resolve(process.cwd(), ".env"),
  ];
  for (const filePath of candidates) {
    if (!fs.existsSync(filePath)) continue;
    const lines = fs.readFileSync(filePath, "utf8").split(/\r?\n/);
    for (const line of lines) {
      const trimmed = line.trim();
      if (!trimmed || trimmed.startsWith("#")) continue;
      const eq = trimmed.indexOf("=");
      if (eq <= 0) continue;
      const k = trimmed.slice(0, eq).trim();
      let v = trimmed.slice(eq + 1).trim();
      if ((v.startsWith('"') && v.endsWith('"')) || (v.startsWith("'") && v.endsWith("'"))) {
        v = v.slice(1, -1);
      }
      if (!process.env[k] && v) {
        process.env[k] = v;
      }
    }
  }
}

export function getEnv(name: string, fallback = ""): string {
  ensureLocalEnvLoaded();
  return (process.env[name] ?? fallback).trim();
}

export function requireEnv(name: string): string {
  const val = getEnv(name);
  if (!val) {
    throw new Error(`Missing required environment variable: ${name}`);
  }
  return val;
}
