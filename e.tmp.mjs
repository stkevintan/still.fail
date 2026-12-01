import fs from "fs";
const ed = (f, a, b) => { let s = fs.readFileSync(f, "utf8"); if (!s.includes(a)) throw new Error("miss " + f + ": " + a.slice(0, 80)); s = s.split(a).join(b); fs.writeFileSync(f, s); };
const F = "src/browser/signin-form.ts";
ed(F, `import { type SignInTarget, isSecureAutofillUrl, sameSiteHost, targetAllowsUrl } from "./psl.ts";`, `import { type LoginRule, loginMatches } from "./login-match.ts";
import { isSecureAutofillUrl, sameSiteHost } from "./psl.ts";`);
ed(F, `  on(site: string): Promise<boolean>;`, `  on(site: string, rules?: readonly LoginRule[]): Promise<boolean>;`);
ed(F, `  /// Whether the tab is on \`site\` (or a host under it without crossing a private PSL boundary) over a secure origin,
  /// locking \`#expectedOrigin\`.
  async on(site: string): Promise<boolean> {
    const url = await this.url();
    if (!isSecureAutofillUrl(url) || !sameSiteHost(hostOf(url), site)) {`, `  /// Whether the tab is on \`site\` (or a host under it without crossing a private PSL boundary) over a secure origin,
  /// and, given a login's \`rules\`, one they let it be typed into: decided on its address read once, the origin it was
  /// decided on locked (\`#expectedOrigin\`) for what is typed until the next.
  async on(site: string, rules?: readonly LoginRule[]): Promise<boolean> {
    const url = await this.url();
    if (!onSite(url, site, rules)) {`);
ed(F, `  async type(kind: FormField, value: string): Promise<boolean> {
    let expectedOrigin = this.#expectedOrigin;
    if (expectedOrigin === null) {
      const url = await this.url();
      if (!isSecureAutofillUrl(url)) return false;
      expectedOrigin = new URL(url).origin;
    }`, `  /// Nothing is typed before \`on\` decided the page.
  async type(kind: FormField, value: string): Promise<boolean> {
    const expectedOrigin = this.#expectedOrigin;
    if (expectedOrigin === null) return false;`);
ed(F, `/// A tab's sign-in form as it is filled`, `/// Whether the page at \`url\` may take a sign-in to \`site\` (and, given a login's \`rules\`, that login): a secure
/// address on the site, by the address the browser has (signin-form.ts's and farview-form.ts's one decision).
export function onSite(url: string, site: string, rules?: readonly LoginRule[]): boolean {
  if (!isSecureAutofillUrl(url) || !sameSiteHost(hostOf(url), site)) return false;
  return rules === undefined || loginMatches(url, rules);
}

/// A tab's sign-in form as it is filled`);
ed(F, `/// \`target\`: what the login may be typed into, as its password manager matched it; the tab's address is checked against
/// it at each step just before typing, a page it does not fit taking nothing.
export async function drive(form: SignInForm, site: string, values: FormValues, used: Set<FormField>, wait: (ms: number) => Promise<void>, target?: SignInTarget): Promise<Driven> {
  for (let step = 0; step < STEPS; step++) {
    if (!(await form.on(site))) return step === 0 ? { state: "person", why: "elsewhere" } : { state: "left" };
    if (target !== undefined && !targetAllowsUrl(target, await form.url())) return step === 0 ? { state: "person", why: "elsewhere" } : { state: "left" };`, `/// \`rules\`: a password manager's login's URI rules (login-match.ts), the page decided on by them at each step just
/// before typing; one they do not let it into takes nothing.
export async function drive(form: SignInForm, site: string, values: FormValues, used: Set<FormField>, wait: (ms: number) => Promise<void>, rules?: readonly LoginRule[]): Promise<Driven> {
  for (let step = 0; step < STEPS; step++) {
    if (!(await form.on(site, rules))) return step === 0 ? { state: "person", why: "elsewhere" } : { state: "left" };`);
const V = "src/browser/farview-form.ts";
ed(V, `import { isSecureAutofillUrl, sameSiteHost } from "./psl.ts";
import { FINDER, type FormAsks, type FormField, LOOK_SCRIPT, type SignInForm } from "./signin-form.ts";`, `import type { LoginRule } from "./login-match.ts";
import { isSecureAutofillUrl } from "./psl.ts";
import { FINDER, type FormAsks, type FormField, LOOK_SCRIPT, type SignInForm, onSite } from "./signin-form.ts";`);
ed(V, `  async on(site: string): Promise<boolean> {
    const url = await this.url();
    if (!isSecureAutofillUrl(url) || !sameSiteHost(hostOf(url), site)) {`, `  /// As signin-form.ts TabForm's: decided on the address read once, its origin locked for what is typed until the next.
  async on(site: string, rules?: readonly LoginRule[]): Promise<boolean> {
    const url = await this.url();
    if (!onSite(url, site, rules)) {`);
ed(V, `  async #currentOrigin(): Promise<string | null> {
    const url = await this.url();
    if (!isSecureAutofillUrl(url)) return null;
    const origin = new URL(url).origin;
    if (this.#expectedOrigin !== null && origin !== this.#expectedOrigin) return null;
    return origin;
  }`, `  /// The origin \`on\` decided on, while the tab is still on it (never one taken in its place: nothing before \`on\`).
  async #currentOrigin(): Promise<string | null> {
    if (this.#expectedOrigin === null) return null;
    const url = await this.url();
    if (!isSecureAutofillUrl(url) || new URL(url).origin !== this.#expectedOrigin) return null;
    return this.#expectedOrigin;
  }`);
const M = "src/vault/module.ts";
ed(M, `        drive: async (session, tab, site, values, used, target) => {`, `        drive: async (session, tab, site, values, used, rules) => {`);
ed(M, `(ms) => wall.sleep(ms), target);`, `(ms) => wall.sleep(ms), rules);`);
console.log("ok");
