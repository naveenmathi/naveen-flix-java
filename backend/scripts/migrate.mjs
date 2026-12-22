import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { neon } from "@neondatabase/serverless";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const rootEnv = path.resolve(__dirname, "..", "..", ".env.local");
const localEnv = path.resolve(__dirname, "..", ".env.local");

function loadEnvFile(filePath) {
  if (!fs.existsSync(filePath)) return;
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
    if (!process.env[k] && v) process.env[k] = v;
  }
}

loadEnvFile(localEnv);
loadEnvFile(rootEnv);

const directUrl = process.env.DATABASE_URL_UNPOOLED || process.env.DATABASE_URL;
if (!directUrl) {
  console.error("Missing DATABASE_URL_UNPOOLED / DATABASE_URL in .env.local");
  process.exit(1);
}

const schemaPath = path.resolve(__dirname, "..", "sql", "schema.sql");
const sqlText = fs.readFileSync(schemaPath, "utf8");
const statements = sqlText
  .split(/;\s*(?:\r?\n|$)/)
  .map((s) => s.trim())
  .filter(Boolean);

const sql = neon(directUrl);
for (let i = 0; i < statements.length; i++) {
  await sql(statements[i]);
}
const tables = await sql`
  SELECT tablename
  FROM pg_tables
  WHERE schemaname = 'public'
  ORDER BY tablename
`;
console.log("Applied schema successfully. Tables:", tables.map((r) => r.tablename).join(", "));
