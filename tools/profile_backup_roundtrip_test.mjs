#!/usr/bin/env node
// Roundtrip schema ekspor profil desktop <-> Android.
//
// Sisi desktop memakai validateImportData + sortedProfiles ASLI dari
// desktop/src/main.js (blok pure-helpers diekstrak apa adanya).
// Sisi Android adalah simulasi setia aturan Backup.parseImport
// (Backup.java tidak bisa jalan di JVM polos tanpa org.json Android):
// app/schema_version wajib, field asing diabaikan, sort_order integer
// 0..100000, pinned boolean, file lama tanpa field baru memakai
// indeks file, entri diurut pinned dulu lalu sort_order.
//
// Jalankan: node tools/profile_backup_roundtrip_test.mjs
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const root = join(dirname(fileURLToPath(import.meta.url)), "..");
const mainJs = readFileSync(join(root, "desktop/src/main.js"), "utf8");
const start = mainJs.indexOf("// [pure-helpers-start]");
const end = mainJs.indexOf("// [pure-helpers-end]");
if (start < 0 || end < 0) throw new Error("pure-helpers block not found");
const helpers = mainJs.slice(start, end);
const THEMES = ["pine", "warm-paper", "midnight-violet", "mono-ink"];
const { validateImportData, sortedProfiles } = new Function(
  "THEMES",
  `${helpers}\nreturn { validateImportData, sortedProfiles };`,
)(THEMES);

// Simulasi Backup.parseImport (Android) untuk field yang relevan.
function androidParseImport(doc) {
  if (!doc || doc.app !== "rustiverse") throw new Error("not a rustiverse backup");
  if (doc.schema_version !== 1) throw new Error("unsupported schema_version");
  if (!Array.isArray(doc.profiles)) throw new Error("profiles missing");
  const settings = doc.settings || {};
  const parsed = {
    theme: THEMES.includes(settings.theme) ? settings.theme : null,
    language: ["en", "id"].includes(settings.language) ? settings.language : null,
    sortMode: ["manual", "name", "role", "status", "recent"]
      .includes(settings.sort_mode) ? settings.sort_mode : null,
    entries: [],
    invalidCount: 0,
  };
  doc.profiles.forEach((entry, i) => {
    const order = entry.sort_order ?? i;
    const pinned = entry.pinned ?? false;
    if (typeof entry.name !== "string" || !entry.name.trim()
        || !Number.isInteger(order) || order < 0 || order > 100000
        || typeof pinned !== "boolean") {
      parsed.invalidCount += 1;
      return;
    }
    parsed.entries.push({
      name: entry.name.trim(),
      role: typeof entry.role === "string" ? entry.role : "",
      taskNote: typeof entry.task_note === "string" ? entry.task_note : "",
      label: typeof entry.label === "string" ? entry.label : "",
      country: typeof entry.country === "string" ? entry.country : "",
      proxyUrl: typeof entry.proxy_url === "string" ? entry.proxy_url : "",
      sortOrder: order,
      pinned,
    });
  });
  parsed.entries.sort((a, b) => Number(b.pinned) - Number(a.pinned)
    || a.sortOrder - b.sortOrder);
  return parsed;
}

function assert(condition, message) {
  if (!condition) throw new Error(`FAIL: ${message}`);
}

const fixture = JSON.parse(readFileSync(
  join(root, "tools/fixtures/profile-export-cross-platform.json"), "utf8"));

// 1) File ekspor (bentuk desktop = bentuk Android) dibaca kedua sisi.
const desktop = validateImportData(structuredClone(fixture));
assert(desktop.ok, `desktop validator: ${desktop.reason}`);
assert(desktop.settings.sort_mode === "manual", "desktop sort_mode");
assert(desktop.profiles.map((p) => p.name).join(",")
  === "manager@example.com,engineer@example.com,qa@example.com",
  "desktop order preserved");
assert(desktop.profiles[0].pinned === true
  && desktop.profiles[0].role === "Manager"
  && desktop.profiles[0].proxy_url === "socks5://proxy.example:1080",
  "desktop pin/role/proxy");

const android = androidParseImport(structuredClone(fixture));
assert(android.sortMode === "manual" && android.theme === "mono-ink"
  && android.language === "id", "android settings");
assert(android.entries.map((p) => p.name).join(",")
  === desktop.profiles.map((p) => p.name).join(","),
  "android order matches desktop");
assert(android.entries[0].pinned && android.entries[0].sortOrder === 0,
  "android pin/order");

// 2) Entri teracak di file tetap kembali ke urutan manual eksplisit.
const shuffled = structuredClone(fixture);
shuffled.profiles.reverse();
assert(validateImportData(shuffled).profiles[0].name
  === "manager@example.com", "desktop reshuffles by sort_order/pinned");
assert(androidParseImport(structuredClone(shuffled)).entries[0].name
  === "manager@example.com", "android reshuffles by sort_order/pinned");

// 3) File lama (sebelum order/pin) tetap terbaca kedua sisi.
const legacy = {
  app: "rustiverse",
  schema_version: 1,
  settings: { theme: "pine", language: "en" },
  profiles: [
    { name: "lama-satu", label: "", country: "", proxy_url: "" },
    { name: "lama-dua", role: "QA", task_note: "Tes", label: "VPN US",
      country: "US", proxy_url: "http://proxy.example:8080" },
  ],
};
const legacyDesktop = validateImportData(structuredClone(legacy));
assert(legacyDesktop.ok, "legacy desktop");
assert(legacyDesktop.profiles[0].sort_order === 0
  && legacyDesktop.profiles[0].pinned === false, "legacy defaults desktop");
const legacyAndroid = androidParseImport(structuredClone(legacy));
assert(legacyAndroid.entries.length === 2
  && legacyAndroid.entries[1].sortOrder === 1, "legacy defaults android");

// 4) Field rahasia asing tidak pernah terbawa hasil parse; kredensial
// proxy diredaksi desktop dan tidak ada di fixture ekspor.
const hostile = structuredClone(fixture);
hostile.profiles[0].password = "should-not-survive";
hostile.profiles[0].cookie = "session=should-not-survive";
hostile.profiles[0].supporter_code = "RVS1-SHOULD-NOT-SURVIVE";
hostile.profiles[0].proxy_url = "socks5://user:secret@proxy.example:1080";
const hostileDesktop = validateImportData(hostile);
assert(hostileDesktop.ok && hostileDesktop.redactedCount === 1,
  "desktop redacts proxy credentials");
assert(!JSON.stringify(hostileDesktop).includes("should-not-survive")
  && !JSON.stringify(hostileDesktop).includes("secret"),
  "desktop drops secret fields");
assert(!JSON.stringify(androidParseImport(structuredClone(fixture)))
  .includes("secret"), "fixture carries no credentials");

// 5) Sort tampil: pinned selalu atas, mode non-manual tidak mengubah
// urutan manual (sort_order utuh setelah sort nama/status/recent).
const profiles = [
  { name: "zeta", role: "", sort_order: 2, pinned: false,
    activity_status: "idle", last_used_at_ms: 10 },
  { name: "alpha", role: "QA", sort_order: 1, pinned: false,
    activity_status: "active", last_used_at_ms: 30 },
  { name: "boss", role: "Manager", sort_order: 5, pinned: true,
    activity_status: "sleeping", sleeping: true, last_used_at_ms: 1 },
];
assert(sortedProfiles(profiles, "manual").map((p) => p.name).join(",")
  === "boss,alpha,zeta", "manual: pinned first then sort_order");
assert(sortedProfiles(profiles, "name")[0].name === "boss",
  "name sort keeps pinned on top");
assert(sortedProfiles(profiles, "status").map((p) => p.name).join(",")
  === "boss,alpha,zeta", "status: pinned, active, idle");
assert(sortedProfiles(profiles, "recent").map((p) => p.name).join(",")
  === "boss,alpha,zeta", "recent: pinned, then last used");
assert(profiles.find((p) => p.name === "boss").sort_order === 5,
  "non-manual sort does not overwrite manual order");

console.log("profile backup roundtrip: all checks passed");
console.log("carried: name, role, task_note, label, country, proxy_url "
  + "(no credentials), sort_order, pinned, settings.theme/language/sort_mode");
console.log("never carried: session/cookie, password, proxy credentials, "
  + "supporter code/tier/serial");
