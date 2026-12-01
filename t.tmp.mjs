import fs from "fs";
const F = "test/passwords.test.ts";
let s = fs.readFileSync(F, "utf8");
const ed = (a, b) => { if (!s.includes(a)) throw new Error("miss: " + a.slice(0, 80)); s = s.split(a).join(b); };
ed(`import { ruleTarget, siteTarget } from "../src/passwords/site-match.ts";`, `import { ruleMayFill, sentRules } from "../src/passwords/site-match.ts";`);
const a = s.indexOf(`test("Bitwarden URI match detection for a site's sign-in`);
const b = s.indexOf(`test("Bitwarden answers a site's sign-in card`);
s = s.slice(0, a) + `test("Bitwarden URI match detection for a site's sign-in card: which logins it lists (the station decides on the page), the default put in", () => {
  const r = (uri: string, match: 0 | 1 | 2 | 3 | 4 | 5) => ({ uri, match });
  // base domain: the registrable domain, private suffixes included
  assert.equal(ruleMayFill(r("https://example.com/login", 0), "accounts.example.com"), true);
  assert.equal(ruleMayFill(r("example.co.uk", 0), "login.example.co.uk"), true);
  assert.equal(ruleMayFill(r("https://other.co.uk", 0), "example.co.uk"), false);
  assert.equal(ruleMayFill(r("https://example.com.evil.test", 0), "example.com"), false);
  assert.equal(ruleMayFill(r("https://alice.github.io", 0), "mallory.github.io"), false);
  assert.equal(ruleMayFill(r("https://alice.github.io/app", 0), "alice.github.io"), true);
  assert.equal(ruleMayFill(r("http://localhost:3000", 0), "localhost"), true);
  assert.equal(ruleMayFill(r("https://EXAMPLE.com./", 0), "example.com"), true);
  // host, starts with, exact: the site or a host under it
  for (const m of [1, 2, 3] as const) {
    assert.equal(ruleMayFill(r("https://www.example.com/login", m), "example.com"), true);
    assert.equal(ruleMayFill(r("https://example.com", m), "accounts.example.com"), false);
    assert.equal(ruleMayFill(r("https://example.com.evil.test/", m), "example.com"), false);
  }
  // a regular expression: one that may take the site's address
  assert.equal(ruleMayFill(r(String.raw\`^https://(www\.)?example\.com/\`, 4), "example.com"), true);
  assert.equal(ruleMayFill(r(String.raw\`^https://other\.test/\`, 4), "example.com"), false);
  assert.equal(ruleMayFill(r("(", 4), "example.com"), false);
  // never, and what is not a web address
  assert.equal(ruleMayFill(r("https://example.com", 5), "example.com"), false);
  assert.equal(ruleMayFill(r("androidapp://com.example", 0), "example.com"), false);
  // the default put in where a URI has none
  assert.deepEqual(sentRules([{ uri: "a.test", match: null }, { uri: "b.test", match: 3 }], 1), [{ uri: "a.test", match: 1 }, { uri: "b.test", match: 3 }]);
});

` + s.slice(b);
ed(`  // Two logins for the site by their URIs' match detection (never and exact ones not): their names to pick from, and
  // the station the login would go to; nothing secret, nothing sent
  const choosing = await ask(12, { site: "example.com" });
  const choices = choosing.ok?.choices as { id: string; name: string; username: string }[];
  assert.deepEqual(choices.map((c) => c.id).sort(), ["ex-1", "ex-2"]);
  assert.equal(choosing.ok?.station, "studio");`, `  // The logins that may fill the site by their URIs' match detection (never ones not): their names and accounts to
  // pick from, and the station the login would go to, named with its id's start; nothing secret, nothing sent
  const choosing = await ask(12, { site: "example.com" });
  const choices = choosing.ok?.choices as { id: string; name: string; username: string }[];
  assert.deepEqual(choices.map((c) => c.id).sort(), ["ex-1", "ex-2", "exact"]);
  assert.equal(choosing.ok?.station, "studio (st)");
  assert.equal(choosing.ok?.stationAddress, "ws/st");`);
ed(`itemId: "ex-1", confirmed: true, expect: "ws/st", keep: false }`, `itemId: "ex-1", account: "carol@work", confirmed: true, expect: "ws/st", keep: false }`);
ed(`    keep: false,
    target: { host: "example.com", match: "host" },
  });`, `    keep: false,
    site: "example.com",
    rules: [{ uri: "https://example.com/login", match: 0 }],
  });`);
ed(`itemId: "other", confirmed: true, expect: "ws/st" }`, `itemId: "other", account: "c", confirmed: true, expect: "ws/st" }`);
ed(`itemId: "never", confirmed: true, expect: "ws/st" }`, `itemId: "never", account: "n", confirmed: true, expect: "ws/st" }`);
ed(`  const moved = await ask(19, { site: "example.com", itemId: "ex-2", confirmed: true, expect: "ws/other" });
  assert.equal(moved.ok?.stationAddress, "ws/st");
  assert.ok(Array.isArray(moved.ok?.choices));
  assert.equal(fills.length, 1);`, `  const moved = await ask(19, { site: "example.com", itemId: "ex-2", account: "carol@home", confirmed: true, expect: "ws/other" });
  assert.equal(moved.ok?.stationAddress, "ws/st");
  assert.ok(Array.isArray(moved.ok?.choices));
  // A pick of another account than the login has now (shown before a sync changed it): the list again, nobody asked
  const asked = biometricAsks;
  const changed = await ask(21, { site: "example.com", itemId: "ex-2", account: "carol@old", confirmed: true, expect: "ws/st" });
  assert.ok(Array.isArray(changed.ok?.choices));
  assert.equal(biometricAsks, asked);
  assert.equal(fills.length, 1);
  // A URI kept without match detection follows the default set in the plugin's settings
  await askCall(host, core, ui, 22, "password.setSettings", { workspace: "ws", defaultMatch: 1 });
  assert.equal((await askCall(host, core, ui, 23, "password.state", { workspace: "ws" })).ok?.defaultMatch, 1);
  await ask(24, { site: "example.com", itemId: "ex-1", account: "carol@work", confirmed: true, expect: "ws/st" });
  assert.deepEqual(fills[1]!.body.rules, [{ uri: "https://example.com/login", match: 1 }]);
  await askCall(host, core, ui, 25, "password.setSettings", { workspace: "ws", defaultMatch: 0 });`);
ed(`(await ask(20, { site: "example.com", itemId: "ex-2", confirmed: true, expect: "ws/st" }))`, `(await ask(20, { site: "example.com", itemId: "ex-2", account: "carol@home", confirmed: true, expect: "ws/st" }))`);
ed(`await ask(18, { site: "example.com", itemId: "ex-2", confirmed: true, expect: "ws/st" });`, `await ask(18, { site: "example.com", itemId: "ex-2", account: "carol@home", confirmed: true, expect: "ws/st" });`);
ed(`  assert.equal(fills.length, 3);
});`, `  assert.equal(fills.length, 4);
});`);
fs.writeFileSync(F, s);
console.log("ok");
