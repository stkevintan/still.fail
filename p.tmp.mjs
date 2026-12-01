import fs from "fs";
const F = "src/views/passwords.ts";
let s = fs.readFileSync(F, "utf8");
const ed = (a, b) => { if (!s.includes(a)) throw new Error("miss: " + a.slice(0, 80)); s = s.split(a).join(b); };
ed(`import { type SiteTarget, siteTarget } from "../passwords/site-match.ts";`, `import { DEFAULT_MATCH, type Match, ruleMayFill, sentRules, uriMatchOf } from "../passwords/site-match.ts";`);
ed(`  timeoutMinutes: number;
  folderName?: string;
};`, `  timeoutMinutes: number;
  folderName?: string;
  /// What a login's URI kept without its own match detection follows on a sign-in card (passwords/site-match.ts).
  defaultMatch?: Match;
};`);
ed(`    folderName: m.config?.folderName ?? "",
    folders:`, `    folderName: m.config?.folderName ?? "",
    defaultMatch: m.config?.defaultMatch ?? DEFAULT_MATCH,
    folders:`);
ed(`        const nextConfig: BitwardenConfig = {
          ...config,
          timeoutMinutes: nextTimeout,
          unlockMethod: nextMethod,
        };`, `        const nextMatch = p.defaultMatch === undefined ? config.defaultMatch : uriMatchOf(p.defaultMatch);
        const nextConfig: BitwardenConfig = {
          ...config,
          timeoutMinutes: nextTimeout,
          unlockMethod: nextMethod,
        };
        if (nextMatch !== null && nextMatch !== undefined && nextMatch !== DEFAULT_MATCH) nextConfig.defaultMatch = nextMatch;
        else delete nextConfig.defaultMatch;`);
// siteLogins
const a = s.indexOf("/// The personal logins of `items`");
const b = s.indexOf("/// The name of the station at `address`");
if (a < 0 || b < 0) throw new Error("siteLogins");
s = s.slice(0, a) + `/// The personal logins of \`items\` (with a password) a sign-in card for \`site\` lists: those whose URI rules may fill a
/// page of it (passwords/site-match.ts, a URI without its own match detection by \`fallback\`); the station decides on
/// the page itself.
function siteLogins(items: readonly BitwardenItem[], site: string, fallback: Match): BitwardenItem[] {
  return items.filter((item) => item.cipherType === 1 && !!item.password && rulesOf(item, fallback).some((r) => ruleMayFill(r, site)));
}

const rulesOf = (item: BitwardenItem, fallback: Match) => sentRules(item.uriRules ?? item.uris.map((uri) => ({ uri, match: null })), fallback);

` + s.slice(b);
ed(`  const name = nameOf(listed.find((s) => isObject(s) && s.id === id));
  if (name === "") return id.slice(0, 8);
  // (two of the workspace's stations of one name: which one, by its id's start)
  const twin = listed.some((s) => isObject(s) && s.id !== id && nameOf(s) === name);
  return twin ? \`\${name} (\${id.slice(0, 6)})\` : name;`, `  const name = nameOf(listed.find((s) => isObject(s) && s.id === id));
  // (always with its id's start: two of one name told apart whatever the list this device holds)
  return name === "" ? id.slice(0, 8) : \`\${name} (\${id.slice(0, 6)})\`;`);
fs.writeFileSync(F, s);
console.log("ok");
