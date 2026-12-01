// still.fail's core in Hermes for the watch (apps/watch: the engine apps/mbui/engine, prebuilt as
// libstillfail_hermes.so, under the watch's own JNI, app/src/main/cpp): as apps/mbui/core/hermes.ts, with the watch's
// profile (core.ts Profile: the chats and a chat's messages as it is opened, no station's history behind). Bundled and
// compiled to bytecode by `ENTRY=apps/watch/core/watch-hermes.ts apps/mbui/scripts/core.sh hermes` (apps/watch/build.sh).
import { takeClock } from "../../mbui/core/clock.ts";
import { startHermes } from "@core/hosts/hermes-start.ts";

startHermes([], "watch");
takeClock();
