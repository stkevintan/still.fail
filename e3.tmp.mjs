import fs from "fs";
const F = "test/vault-signin.test.ts";
let s = fs.readFileSync(F, "utf8");
const ed = (a, b) => { if (!s.includes(a)) throw new Error("miss: " + a.slice(0, 80)); s = s.split(a).join(b); };
s = s.slice(0, s.indexOf(`test("a login given for a target`));
ed(`import { type SignInTarget, signInTargetOf, targetAllowsUrl, targetFitsSite } from "../src/browser/psl.ts";`, `import { type LoginRule, loginMatches, loginRulesOf } from "../src/browser/login-match.ts";
import { TabForm, drive } from "../src/browser/signin-form.ts";`);
ed(`  const targets: (SignInTarget | undefined)[] = [];`, `  const rules: (readonly LoginRule[] | undefined)[] = [];`);
ed(`      drive: async (_s, _t, _site, values, usedFields, target) => {`, `      drive: async (_s, _t, _site, values, usedFields, given) => {`);
ed(`        targets.push(target);`, `        rules.push(given);`);
ed(`driven, targets, kept,`, `driven, rules, kept,`);
s += `test("a password manager's login (fill-for): for the card's own site, the record replaced whole, typed under its rules; no account or password but another such login after it", async () => {
  const w = world();
  await w.signIns.ask("s1", { site: "github.com", reason: "看 PR" });
  const rules: LoginRule[] = [{ uri: "https://github.com/login", match: 1 }];
  const pat = { username: "pat", password: "pw" };
  // the card's own host, exactly
  assert.match(w.signIns.fill("pat@example.com", "ws", "g1", pat, { site: "gist.github.com", rules })!, /for github.com, not gist.github.com/);
  assert.match(w.signIns.fill("pat@example.com", "ws", "g1", { code: "123456" }, { site: "github.com", rules })!, /gives its password/);
  assert.equal(w.driven.length, 0);
  w.answers.push({ state: "code" });
  assert.equal(w.signIns.fill("pat@example.com", "ws", "g1", pat, { site: "github.com", rules }), null);
  await tick();
  assert.deepEqual(w.rules, [rules]);
  // a login of its own after it: refused; a code typed on the card goes on under the same rules
  assert.match(w.signIns.fill("pat@example.com", "ws", "g1", { password: "other" })!, /only another such login/);
  w.answers.push({ state: "code" });
  assert.equal(w.signIns.fill("pat@example.com", "ws", "g1", { code: "123456" }), null);
  await tick();
  assert.deepEqual(w.rules, [rules, rules]);
  assert.deepEqual(w.driven[1], { values: { username: "pat", password: "pw", code: "123456" }, used: ["username", "password"] });
  // another login replaces the whole record: its values alone, nothing taken as typed, its rules
  const other: LoginRule[] = [{ uri: "github.com", match: 0 }];
  w.answers.push({ state: "left" });
  assert.equal(w.signIns.fill("pat@example.com", "ws", "g1", { password: "pw2" }, { site: "github.com", rules: other }), null);
  await tick();
  assert.deepEqual(w.driven[2], { values: { password: "pw2" }, used: [] });
  assert.deepEqual(w.rules[2], other);
});

test("a filled-by-login sign-in whose login was let go takes no code without it", async () => {
  const w = world();
  await w.signIns.ask("s1", { site: "github.com", reason: "看 PR" });
  w.answers.push({ state: "code" });
  assert.equal(w.signIns.fill("pat@example.com", "ws", "g1", { password: "pw" }, { site: "github.com", rules: [{ uri: "github.com", match: 0 }] }), null);
  await tick();
  for (const f of w.timers.splice(0)) f();
  assert.match(w.signIns.fill("pat@example.com", "ws", "g1", { code: "123456" })!, /no longer held/);
});

test("a login's rules decide the page as Bitwarden does: base domain with private suffixes, host and port, starts with, exact, regular expression, never", () => {
  const m = (url: string, uri: string, match: LoginRule["match"]) => loginMatches(url, [{ uri, match }]);
  assert.equal(m("https://gist.github.com/x", "https://github.com/login", 0), true);
  assert.equal(m("https://github.com.evil.test/", "https://github.com", 0), false);
  assert.equal(m("https://mallory.github.io/", "https://alice.github.io", 0), false);
  assert.equal(m("https://alice.github.io/app", "alice.github.io", 0), true);
  assert.equal(m("https://GitHub.com./", "github.com", 0), true);
  assert.equal(m("https://xn--bcher-kva.example/", "https://bücher.example", 1), true);
  assert.equal(m("https://www.github.com/", "https://github.com", 1), false);
  assert.equal(m("https://github.com:8443/", "https://github.com", 1), false);
  assert.equal(m("https://github.com:8443/", "https://github.com:8443/x", 1), true);
  assert.equal(m("https://github.com/login?x=1", "https://github.com/login", 2), true);
  assert.equal(m("https://github.com/logout", "https://github.com/login", 2), false);
  assert.equal(m("https://github.com/login", "https://github.com/login", 3), true);
  assert.equal(m("https://github.com/login?x", "https://github.com/login", 3), false);
  assert.equal(m("https://github.com/session", "^https://github\\.com/(login|session)", 4), true);
  assert.equal(m("https://evil.test/?https://github.com/login", "^https://github\\.com/", 4), false);
  assert.equal(m("https://github.com/", "(", 4), false);
  assert.equal(m("https://github.com/", "https://github.com", 5), false);
  assert.equal(m("javascript:alert(1)", "github.com", 0), false);
  assert.deepEqual(loginRulesOf([{ uri: " github.com ", match: 0 }]), [{ uri: "github.com", match: 0 }]);
  assert.equal(loginRulesOf([]), null);
  assert.equal(loginRulesOf([{ uri: "github.com", match: null }]), null);
  assert.equal(loginRulesOf([{ uri: "github.com", match: 6 }]), null);
});

test("a tab's form decides on its address read once just before typing, by the login's rules, and types nothing before", async () => {
  const sent: { method: string; params: any }[] = [];
  let url = "https://github.com/login";
  const cdp = {
    send: async (method: string, params: any) => {
      sent.push({ method, params });
      if (method === "Target.getTargetInfo") return { targetInfo: { url } };
      if (method === "Page.getFrameTree") return { frameTree: { frame: { id: "F1" } } };
      if (method === "Page.createIsolatedWorld") return { executionContextId: 1 };
      if (method === "Runtime.evaluate") return { result: { value: String(params.expression).startsWith("((kind") ? "done" : { username: false, password: true, code: false, blocked: false } } };
      return {};
    },
    close: () => {},
  } as any;
  const form = new TabForm(cdp, "S", "T");
  assert.equal(await form.type("password", "pw"), false, "nothing typed before the page is decided");
  assert.equal(await form.on("github.com", [{ uri: "https://github.com/session", match: 3 }]), false);
  assert.equal(await form.on("github.com", [{ uri: "https://github.com/login", match: 3 }]), true);
  sent.length = 0;
  assert.equal(await form.type("password", "pw"), true);
  // the origin decided on carried into the page's own check, no second read of the address
  assert.equal(sent.filter((s) => s.method === "Target.getTargetInfo").length, 0);
  assert.match(sent.find((s) => s.method === "Runtime.evaluate")!.params.expression, /"https:\/\/github\.com"\)$/);
  // a page the rules do not let the login into takes nothing
  url = "https://github.com/logout";
  const got = await drive(form, "github.com", { password: "pw" }, new Set(), async () => {}, [{ uri: "https://github.com/login", match: 3 }]);
  assert.deepEqual(got, { state: "person", why: "elsewhere" });
});
`;
fs.writeFileSync(F, s);
console.log("ok");
