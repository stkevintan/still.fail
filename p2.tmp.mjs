import fs from "fs";
const F = "src/views/passwords.ts";
let s = fs.readFileSync(F, "utf8");
const a = s.indexOf("      // A site's sign-in card answered from Bitwarden");
const b = s.indexOf(`      case "deny": {`);
if (a < 0 || b < 0) throw new Error("anchors");
s = s.slice(0, a) + `      // A site's sign-in card answered from Bitwarden (\`{station, session?, id, site, itemId?, account?, expect?,
      // confirmed?, keep?}\`). Asked first (nothing picked and confirmed), it answers the site's logins to pick from and the
      // station they would go to (\`{station, stationAddress, choices}\`: names and accounts, nothing secret). Picked on the
      // card, which names the station and account, the pick is held to both (\`expect\`, the station's address the list
      // gave; \`account\`, the account it showed): the chat moved since, or the login's account changed, the list again.
      // Then the person's presence is asked, the plugin read again (held to both again), and the login's account,
      // password, one-time code and URI rules sent to that station's \`fill-for\` with the card's site: the station decides
      // by the rules, on the tab's own address just before typing, which page takes it. The chat's station is the one it
      // is on now (a chat moved: its card's, never the page's it was opened from).
      case "signinFill": {
        const given = typeof p.station === "string" ? p.station : "";
        const session = typeof p.session === "string" ? p.session : "";
        const id = typeof p.id === "string" ? p.id.trim() : "";
        const site = typeof p.site === "string" ? p.site.trim().toLowerCase() : "";
        if (given === "" || id === "" || site === "") return yield* fail("password_invalid", t("core-views.passwords.missingRequest"));
        const station = (session !== "" ? inner.data.chatNow(given, { session })?.station : undefined) ?? given;
        const stationName = stationNameOf(inner, station);
        const m0 = mem(inner);
        if (!m0.enabled) return yield* fail("password_disabled", t("core-views.passwords.disabled"));
        if (!m0.config) return yield* fail("password_disconnected", t("core-views.passwords.signinConnect"));
        // (locked: a biometric unlock is asked now, the person having pressed for it; a PIN or the master password is
        // typed where the plugin is)
        if (!bitwardenProvider(m0).isUnlocked()) {
          if (m0.config.unlockMethod !== "biometric") return yield* fail("password_locked", t("core-views.passwords.signinUnlock"));
          yield* runCall(inner, { ...call, name: "unlock", params: {} }, ctx);
        }
        const m = mem(inner);
        if (!m.config || !bitwardenProvider(m).isUnlocked()) return yield* fail("password_locked", t("core-views.passwords.signinUnlock"));
        const fallback = m.config.defaultMatch ?? DEFAULT_MATCH;
        const logins = siteLogins(visibleItems(m), site, fallback);
        // (what the card lists: the station each pick goes to, by its address, and each login's account, a pick held to both)
        const listed = (of: readonly BitwardenItem[]) => ({
          station: stationName,
          stationAddress: station,
          choices: of.slice(0, 10).map((it) => ({ id: it.id, name: it.name, username: it.username ?? "" })),
        });
        if (logins.length === 0) {
          if (isConfiguredFolderMissing(m)) {
            return yield* fail("password_folder_missing", t("core-views.passwords.folderMissing", { folder: m.config.folderName!.trim() }));
          }
          if (m.config.folderName?.trim() && siteLogins(m.items, site, fallback).length > 0) {
            return yield* fail("password_outside_folder", t("core-views.passwords.outsideFolder", { folder: m.config.folderName!.trim() }));
          }
          return yield* fail("password_no_match", t("core-views.passwords.signinNone", { host: site }));
        }
        const itemId = typeof p.itemId === "string" ? p.itemId : "";
        const account = typeof p.account === "string" ? p.account : "";
        const expect = typeof p.expect === "string" ? p.expect : "";
        if (itemId === "" || p.confirmed !== true || expect !== station) return listed(logins);
        const picked = logins.find((it) => it.id === itemId);
        if (!picked) return yield* fail("password_no_match", t("core-views.passwords.signinNone", { host: site }));
        if ((picked.username ?? "") !== account) return listed(logins);
        yield* askPerson(
          inner,
          t("core-views.passwords.signinReason", { name: picked.name, account: picked.username || "—", host: site, station: stationName }),
          "password_refused",
        );
        // (read again as the person answered: the plugin locked, turned off or its folder changed meanwhile, nothing goes;
        // its account changed by a sync meanwhile, not the one the person was shown: the list again)
        const m1 = mem(inner);
        if (!m1.enabled || !m1.config || !bitwardenProvider(m1).isUnlocked()) return yield* fail("password_locked", t("core-views.passwords.signinUnlock"));
        const fallback1 = m1.config.defaultMatch ?? DEFAULT_MATCH;
        const now = siteLogins(visibleItems(m1), site, fallback1);
        const item = now.find((it) => it.id === itemId);
        if (!item) return yield* fail("password_no_match", t("core-views.passwords.signinNone", { host: site }));
        if ((item.username ?? "") !== account) return listed(now);
        const code = item.totp ? totpCode(item.totp, nowS(inner)) : null;
        const body: Record<string, unknown> = {
          ...(item.username ? { username: item.username } : {}),
          password: item.password!,
          ...(code ? { code } : {}),
          ...(typeof p.keep === "boolean" ? { keep: p.keep } : {}),
          site,
          rules: rulesOf(item, fallback1).slice(0, 100),
        };
        // (to the route that decides by the rules: a station from before it has none and types nothing, said so; what a
        // station said in refusing is not said on: told in fixed words, nothing of what was sent echoed)
        yield* Effect.mapError(
          askStation(inner, station, "POST", \`/browser/sign-ins/\${encodeURIComponent(id)}/fill-for\`, body, ctx),
          (e) => e.status === 404
            ? new CoreError("password_station_old", t("core-views.passwords.signinStationOld"))
            : new CoreError("password_fill_failed", t("core-views.passwords.signinFillFailed")),
        );
        if (m1.unlocked) armLockTimer(inner);
        return { filled: true, name: item.name };
      }

` + s.slice(b);
fs.writeFileSync(F, s);
console.log("ok");
