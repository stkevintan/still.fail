import fs from "fs";
const F = "src/vault/signin.ts";
let s = fs.readFileSync(F, "utf8");
const ed = (a, b) => { if (!s.includes(a)) throw new Error("miss: " + a.slice(0, 80)); s = s.split(a).join(b); };
ed(`import { type SignInTarget, isPublicSuffix, sameSiteHost, targetFitsSite } from "../browser/psl.ts";`, `import type { LoginRule } from "../browser/login-match.ts";
import { isPublicSuffix, sameSiteHost } from "../browser/psl.ts";`);
ed(`  keep?: boolean; save?: string; kept?: Request["status"];
  thread?: number; cardTs?: string;
};`, `  keep?: boolean; save?: string; kept?: Request["status"];
  thread?: number; cardTs?: string;
  /// Filled from a password manager's login with its URI rules (\`fill-for\`): only another such login replaces it.
  byLogin?: boolean;
};`);
ed(`    drive(session: string, tab: string, site: string, values: FormValues, used: Set<FormField>, target?: SignInTarget): Promise<Driven>;`, `    drive(session: string, tab: string, site: string, values: FormValues, used: Set<FormField>, rules?: readonly LoginRule[]): Promise<Driven>;`);
ed(`type Held = { values: FormValues; used: Set<FormField>; drop: () => void; target?: SignInTarget };`, `/// What the app gave for an ask, held while it is filled: what was typed of it (\`used\`), and a password manager's
/// login's URI rules (\`fill-for\`), the page decided on by them just before each typing step. One record, replaced whole.
type Held = { values: FormValues; used: Set<FormField>; drop: () => void; rules?: readonly LoginRule[] };`);
ed(`  /// \`target\`: what the login may be typed into (\`fill-for\`, a password manager's match): refused where it does not fit
  /// the sign-in's site, and held to the tab's address just before typing.
  fill(email: string, ws: string, id: string, values: FormValues & { keep?: boolean }, target?: SignInTarget): string | null {
    const x = this.#theirs(email, ws, id);
    if (typeof x === "string") return x;
    if (x.status === "filling") return "the sign-in is being filled";
    if (target !== undefined && !targetFitsSite(target, x.site)) return \`the login is not for \${x.site}\`;
    const given: FormValues = {};
    for (const k of ["username", "password", "code"] as const) {
      const v = values[k];
      if (typeof v === "string" && v !== "" && v.length <= 4096) given[k] = v;
    }
    if (Object.keys(given).length === 0) return "nothing to fill: give username, password or code";
    const held: Held = this.#held.get(id) ?? { values: {}, used: new Set<FormField>(), drop: () => {} };
    // (a login given for a target is held to it; a later code alone keeps it)
    if (target !== undefined) held.target = target;
    else if (given.username !== undefined || given.password !== undefined) delete held.target;
    // (a code is typed once; a new one may be asked again)
    if (given.code !== undefined) held.used.delete("code");
    held.values = { ...held.values, ...given };
    this.#hold(id, held);`, `  /// \`login\` (\`fill-for\`): a password manager's login, for the card's own site (\`site\`, its host exactly) with its URI
  /// rules: the whole record held replaced by it, and typed only into a page its rules let it into. A sign-in filled so
  /// takes no account or password without them; a code alone (the one the page asks, typed on the card) goes on under
  /// the rules held, and none is typed once they are let go.
  fill(email: string, ws: string, id: string, values: FormValues & { keep?: boolean }, login?: { site: string; rules: readonly LoginRule[] }): string | null {
    const x = this.#theirs(email, ws, id);
    if (typeof x === "string") return x;
    if (x.status === "filling") return "the sign-in is being filled";
    const given: FormValues = {};
    for (const k of ["username", "password", "code"] as const) {
      const v = values[k];
      if (typeof v === "string" && v !== "" && v.length <= 4096) given[k] = v;
    }
    if (Object.keys(given).length === 0) return "nothing to fill: give username, password or code";
    const before = this.#held.get(id);
    let held: Held;
    if (login !== undefined) {
      if (login.site !== x.site) return \`the sign-in is for \${x.site}, not \${login.site}\`;
      if (given.password === undefined) return "a password manager's login gives its password";
      this.#forget(id);
      held = { values: given, used: new Set<FormField>(), drop: () => {}, rules: login.rules };
      x.byLogin = true;
    } else if (x.byLogin === true) {
      if (given.username !== undefined || given.password !== undefined) return "the sign-in was filled from a password manager's login: only another such login (fill-for) replaces it";
      if (before?.rules === undefined) return "the password manager's login is no longer held: pick it again on the card";
      held = before;
    } else {
      held = before ?? { values: {}, used: new Set<FormField>(), drop: () => {} };
    }
    // (a code is typed once; a new one may be asked again)
    if (given.code !== undefined) held.used.delete("code");
    held.values = { ...held.values, ...given };
    this.#hold(id, held);`);
ed(`held.values, held.used, held.target);`, `held.values, held.used, held.rules);`);
fs.writeFileSync(F, s);
const R = "src/api/routes/signins.ts";
let r = fs.readFileSync(R, "utf8");
const er = (a, b) => { if (!r.includes(a)) throw new Error("miss: " + a.slice(0, 80)); r = r.split(a).join(b); };
er(`import { signInTargetOf } from "../../browser/psl.ts";`, `import { loginRulesOf } from "../../browser/login-match.ts";`);
er(`POST browser/sign-ins/<id>/fill-for
// \`{…, target: {host, match}}\` (the same, for what the login may be typed into: checked against the sign-in's site and,
// just before typing, the tab's address),`, `POST browser/sign-ins/<id>/fill-for
// \`{…, site, rules: [{uri, match}]}\` (a password manager's login for the card's site, with its URI rules: the page it is
// typed into decided by them just before typing),`);
er(`        const target = signInTargetOf(o.target);
        if (target === null) return answered("target is {host, match: domain or host}");`, `        const rules = loginRulesOf(o.rules);
        if (rules === null || typeof o.site !== "string") return answered("give site and rules: [{uri, match: 0 to 5}]");`);
er(`        }, target));`, `        }, { site: o.site, rules }));`);
fs.writeFileSync(R, r);
console.log("ok");
