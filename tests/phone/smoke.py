#!/usr/bin/env python3
"""Phone robustness test, run on an Android phone emulator by .github/workflows/phone-smoke-test.yml.

1. Adds the sample playlist through the app's own screens (taps and typing).
2. Walks the main journeys: Home, search -> title -> Back, Live TV (tune, full screen,
   guide grid), Movies, Series (episode -> player), Settings, rotation.
3. Runs Android's "monkey" (thousands of random taps, swipes and key presses inside
   the app only).
4. Reports every crash (with its stack trace) and every freeze (ANR).

The report is printed to the log and written to $OUT/report.md.
"""
import os, re, subprocess, time
import xml.etree.ElementTree as ET

PKG = "com.techgorb.iptvplayer.native"
HOME_ACTIVITY = f"{PKG}/com.techgorb.iptv.nativeapp.ui.MobileHomeActivity"
OUT = os.environ.get("OUT", "phone-out")
PLAYLIST = os.environ.get("PLAYLIST_URL", "")
MONKEY_EVENTS = int(os.environ.get("MONKEY_EVENTS", "6000"))
os.makedirs(OUT, exist_ok=True)
report, problems = [], []


def adb(*args, timeout=90):
    try:
        return subprocess.run(["adb", *args], capture_output=True, text=True, timeout=timeout).stdout
    except subprocess.TimeoutExpired:
        return ""


def sh(*args, timeout=90):
    return adb("shell", *args, timeout=timeout)


def note(where, msg):
    problems.append(f"**{where}**: {msg}")


def step(msg):
    report.append(f"- {msg}")
    print(msg, flush=True)


def shot(name):
    """Screenshot plus the screen's layout (text, sizes, positions) for the review."""
    path = os.path.join(OUT, f"{name}.png")
    sh("screencap", "-p", "/data/local/tmp/shot.png")
    adb("pull", "/data/local/tmp/shot.png", path)
    if not os.path.exists(path) or os.path.getsize(path) < 1000:
        # The software-GPU emulator can return empty device captures: ask the emulator itself.
        tmp = os.path.abspath(os.path.join(OUT, "_emu_shots"))
        os.makedirs(tmp, exist_ok=True)
        before = set(os.listdir(tmp))
        adb("emu", "screenrecord", "screenshot", tmp)
        time.sleep(1.5)
        new = [f for f in os.listdir(tmp) if f not in before and f.endswith(".png")]
        if new:
            os.replace(os.path.join(tmp, new[0]), path)
    if not os.path.exists(path) or os.path.getsize(path) < 1000:
        raw = subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True, timeout=60).stdout
        if len(raw) > 1000:
            open(path, "wb").write(raw)
    ok = os.path.exists(path) and os.path.getsize(path) >= 1000
    if not ok and not getattr(shot, "warned", False):
        shot.warned = True
        note("Screenshots", "screen capture returned empty images on this emulator")
    save_screen(name)


def playlist_names():
    """Live channel and movie names from the sample playlist, to tap whichever is on screen."""
    live, movies = [], []
    path = os.path.join(os.path.dirname(os.path.abspath(__file__)), "sample.m3u")
    for line in open(path, encoding="utf-8"):
        if line.startswith("#EXTINF"):
            name = line.rsplit(",", 1)[-1].strip()
            if 'tvg-type="movie"' in line:
                movies.append(name)
            elif 'tvg-type="series"' not in line and "S0" not in name:
                live.append(name)
    return live, movies


def save_screen(name):
    root = dump()
    with open(os.path.join(OUT, f"{name}.xml"), "w") as f:
        f.write(ET.tostring(root, encoding="unicode") if root is not None else "no dump")


def preview_box():
    """Bounds of the Live preview (its full-screen button) and the Back arrow above it."""
    n = find("Open full-screen player")
    return bounds(n) if n is not None else None


def find_any(names):
    root = dump()
    for name in names:
        n = find(name, root)
        if n is not None:
            return name
    return None


def app_dump():
    """The app's own layout dump (emulator test builds): works while video plays."""
    sh("am", "broadcast", "-a", "com.techgorb.aurea.TEST_DUMP_UI", "-p", PKG)
    time.sleep(0.6)
    xml = sh("run-as", PKG, "cat", "files/ui.xml")
    if "<hierarchy" in xml:
        try:
            return ET.fromstring(xml[xml.index("<hierarchy"):])
        except ET.ParseError:
            return None
    return None


def dump():
    if re.search(r"Player|Vlc", top_activity()):
        # Video plays here: uiautomator waits ~10 s for an idle screen (the controls hide
        # meanwhile). The app's own dump answers at once.
        root = app_dump()
        if root is not None:
            return root
    for _ in range(3):
        sh("rm", "-f", "/sdcard/u.xml")   # never read the previous screen's file
        out = sh("uiautomator", "dump", "/sdcard/u.xml")
        if "ERROR" not in out:
            xml = sh("cat", "/sdcard/u.xml")
            if "<hierarchy" in xml:
                try:
                    return ET.fromstring(xml[xml.index("<hierarchy"):])
                except ET.ParseError:
                    pass
        # Video on screen: uiautomator cannot get an idle screen. Ask the app instead.
        root = app_dump()
        if root is not None:
            return root
        time.sleep(1)
    return None


def bounds(n):
    v = list(map(int, re.findall(r"-?\d+", n.get("bounds", "[0,0][0,0]"))))
    return tuple(v) if len(v) == 4 else (0, 0, 0, 0)


def texts(root):
    return " ".join((n.get("text") or "") + " " + (n.get("content-desc") or "") for n in root.iter("node")) if root is not None else ""


def find(text, root=None, exact_first=True):
    root = root if root is not None else dump()
    if root is None:
        return None
    nodes = list(root.iter("node"))
    t = text.lower()
    exact = [n for n in nodes if t in ((n.get("text") or "").strip().lower(), (n.get("content-desc") or "").strip().lower())]
    loose = [n for n in nodes if t in ((n.get("text") or "") + " " + (n.get("content-desc") or "")).lower()]
    for n in (exact + loose) if exact_first else loose:
        l, tp, r, bt = bounds(n)
        if r - l > 2 and bt - tp > 2:
            return n
    return None


def tap(text, wait=2.0, root=None):
    n = find(text, root)
    if n is None:
        return False
    l, tp, r, bt = bounds(n)
    sh("input", "tap", str((l + r) // 2), str((tp + bt) // 2))
    time.sleep(wait)
    return True


def tap_scrolling(text, wait=2.0, swipes=6):
    """Tap `text`, scrolling the page down to find it if needed."""
    for _ in range(swipes + 1):
        if tap(text, wait):
            return True
        swipe_up(0.8)
    return False


def size():
    m = re.search(r"(\d+)x(\d+)", sh("wm", "size"))
    return (int(m.group(1)), int(m.group(2))) if m else (1080, 1920)


def swipe_up(wait=0.6, fast=False):
    w, h = size()
    sh("input", "swipe", str(w // 2), str(int(h * 0.75)), str(w // 2), str(int(h * 0.3)), "120" if fast else "350")
    time.sleep(wait)


def swipe_down(wait=0.6, fast=False):
    w, h = size()
    sh("input", "swipe", str(w // 2), str(int(h * 0.3)), str(w // 2), str(int(h * 0.75)), "120" if fast else "350")
    time.sleep(wait)


def back(wait=1.5):
    sh("input", "keyevent", "4")
    time.sleep(wait)


def hide_keyboard():
    """Close the on-screen keyboard if it is up (swipes over it would glide-type)."""
    if "mInputShown=true" in sh("dumpsys", "input_method"):
        sh("input", "keyevent", "4")
        time.sleep(0.8)


def type_text(t, close_keyboard=True):
    sh("input", "text", t.replace(" ", "%s"))
    time.sleep(0.8)
    if close_keyboard:
        hide_keyboard()


def top_activity():
    out = sh("dumpsys", "activity", "activities")
    m = re.search(r"(?:mResumedActivity|topResumedActivity)[^\n]*?\{[^}]*? ([\w.]+/[\w.$]+)", out)
    return m.group(1).split(".")[-1] if m else "?"


def in_app():
    return PKG in sh("dumpsys", "window", "windows").split("mCurrentFocus", 1)[-1][:300]


def dismiss_dialogs():
    for _ in range(4):
        root = dump()
        hit = next((t for t in ("I understand", "Not now", "Skip this version", "Later", "Allow", "OK") if find(t, root) is not None), None)
        if not hit:
            return
        tap(hit, 1.5, root)


def home():
    sh("am", "start", "-f", "0x10008000", "-n", HOME_ACTIVITY)
    time.sleep(3)
    dismiss_dialogs()


def frames(label):
    out = sh("dumpsys", "gfxinfo", PKG)
    total = re.search(r"Total frames rendered: (\d+)", out)
    janky = re.search(r"Janky frames: (\d+) \(([\d.]+)%\)", out)
    p90 = re.search(r"90th percentile: (\d+)ms", out)
    if total:
        step(f"{label}: frames {total.group(1)}, janky {janky.group(2) if janky else '?'}%, 90th percentile {p90.group(1) if p90 else '?'} ms")
    sh("dumpsys", "gfxinfo", PKG, "reset")


def nav(tab):
    """Bottom menu bar."""
    return tap(tab, 3) or tap(f"{tab}, selected", 3)


# ---------------------------------------------------------------- journeys

def tap_field_after(value):
    """Tap the text field that follows the field holding `value` (form order)."""
    root = dump()
    if root is None:
        return False
    fields = [n for n in root.iter("node") if n.get("class") == "android.widget.EditText"]
    for i, n in enumerate(fields[:-1]):
        if (n.get("text") or "").strip() == value:
            l, tp, r, bt = bounds(fields[i + 1])
            if r - l > 2 and bt - tp > 2:
                sh("input", "tap", str((l + r) // 2), str((tp + bt) // 2))
                time.sleep(1)
                return True
    return False


def add_source():
    if not (tap("Add your first source", 3) or tap("Add source", 3)):
        note("Add source", "no 'Add source' button on the first screen"); return False
    if not tap("M3U", 3):
        note("Add source", "no M3U choice"); return False
    if not tap("e.g. My IPTV", 1):
        note("Add source", "name field not found"); return False
    type_text("Test")
    if not (tap_field_after("Test") or tap_scrolling("M3U link or file", 1)):
        root = dump()
        with open(os.path.join(OUT, "add-source-screen.xml"), "w") as f:
            f.write(ET.tostring(root, encoding="unicode") if root is not None else "no dump")
        note("Add source", "playlist link field not found (screen saved as add-source-screen.xml)"); return False
    type_text(PLAYLIST)
    sh("input", "keyevent", "111")
    time.sleep(1)
    if not tap_scrolling("Save and import library", 3):
        note("Add source", "'Save and import library' not found"); return False
    step("source saved; importing")
    time.sleep(35)
    dismiss_dialogs()
    return True


def journey_home_search():
    home()
    shot("home")
    sh("dumpsys", "gfxinfo", PKG, "reset")
    for _ in range(4):
        swipe_up(0.4, fast=True)
    for _ in range(4):
        swipe_down(0.4, fast=True)
    frames("Home fast scrolling")
    if not tap("Search movies, series and channels", 1):
        note("Home search", "search box not found"); return
    type_text("Silver")
    time.sleep(5)
    sh("input", "keyevent", "111")
    time.sleep(1)
    if not tap_scrolling("Silver Lake", 4, swipes=3):
        note("Home search", "result 'Silver Lake' not shown"); return
    step(f"search result opened: {top_activity()}")
    back(3)
    kept = "Silver Lake" in texts(dump())
    step(f"Back from the title: search results still shown = {kept}")
    if not kept:
        note("Home search", "Back from a title opened from search lost the results")


def journey_live():
    home()
    if not nav("Live"):
        note("Live TV", "menu tab not found"); return
    time.sleep(3)
    dismiss_dialogs()
    shot("live")
    sh("dumpsys", "gfxinfo", PKG, "reset")
    for _ in range(3):
        swipe_up(0.4, fast=True)
    for _ in range(3):
        swipe_down(0.4, fast=True)
    frames("Live channel list fast scrolling")
    channel = find_any(playlist_names()[0])
    if channel is None or not tap(channel, 8):
        save_screen("live-screen"); note("Live TV", "no channel from the playlist on screen (live-screen.xml)"); return
    step(f"tuned '{channel}'; screen: {top_activity()}")
    before = preview_box()
    tap(channel, 5)   # tapping the playing channel again opens full screen
    act = top_activity()
    step(f"tapped it again -> {act}")
    if "Player" in act or "Vlc" in act:
        shot("player_live")
        w, h = size()
        sh("input", "tap", str(w // 2), str(h // 2)); time.sleep(1.5)   # show controls
        shot("player_live_controls")
        back(3)
        time.sleep(2)
        after = preview_box()
        step(f"preview position before full screen {before}, after {after}")
        if before and after and abs(after[1] - before[1]) > 12:
            save_screen("live-after-fullscreen")
            note("Live TV", f"preview moved after leaving full screen: top {before[1]} -> {after[1]} (live-after-fullscreen.xml)")
    if tap("TV guide grid", 5):
        step(f"guide grid: {top_activity()}")
        w, h = size()
        sh("input", "swipe", str(int(w * 0.8)), str(h // 2), str(int(w * 0.3)), str(h // 2), "200"); time.sleep(1)
        swipe_up(1)
        shot("guide_grid")
        back(2)
    else:
        note("Live TV", "'TV guide grid' button not found")


def journey_movies():
    home()
    if not nav("Movies"):
        note("Movies", "menu tab not found"); return
    time.sleep(3)
    shot("movies")
    sh("dumpsys", "gfxinfo", PKG, "reset")
    for _ in range(3):
        swipe_up(0.4, fast=True)
    for _ in range(3):
        swipe_down(0.4, fast=True)
    frames("Movies grid fast scrolling")
    movie = find_any(playlist_names()[1])
    if movie is not None and tap(movie, 3):
        step(f"opened a movie: {top_activity()}")
        shot("movie_details")
        if tap("Mark as watched", 2):
            ok = find("Watched. Tap to mark as not watched") is not None
            step(f"movie marked as watched: {ok}")
            if not ok:
                note("Movies", "Mark as watched did not change the button")
        else:
            note("Movies", "no Mark as watched button on the movie screen")
        back(2)
    else:
        save_screen("movies-screen"); note("Movies", "no movie poster to open (movies-screen.xml)")
    if tap("Category", 2):
        shot("movies_categories")
        back(1.5)


def journey_series():
    home()
    if not nav("Series"):
        note("Series", "menu tab not found"); return
    time.sleep(3)
    if not (tap("Garden Club", 4) or tap("Space Patrol", 4)):
        note("Series", "no series to open"); return
    step(f"opened a series: {top_activity()}")
    shot("series")
    time.sleep(3)   # episodes load
    if tap_scrolling("Mark as watched", 2, swipes=2):
        ok = find("✓  Watched") is not None
        step(f"series marked as watched: {ok}")
        if not ok:
            note("Series", "Mark as watched did not change the button")
        swipe_down(0.6)
    else:
        note("Series", "no Mark as watched button on the series screen")
    if tap("Play episode", 8):
        step(f"episode -> {top_activity()}")
        shot("player_episode")
        back(3)
    else:
        note("Series", "no episode to play")
    back(2)


def journey_settings():
    home()
    if not nav("Settings"):
        note("Settings", "menu tab not found"); return
    time.sleep(2)
    shot("settings_hub")
    swipe_up(0.8); shot("settings_hub_2"); swipe_down(0.8); swipe_down(0.8)
    for row in ("Back up or restore", "Playback", "Subtitles", "Privacy & profiles", "Downloads & data", "Movie info (TMDB)"):
        if tap_scrolling(row, 2, swipes=2):
            name = "settings_" + re.sub(r"\W+", "_", row.lower())
            shot(name)
            # Every part of the page, for the visual review.
            for i in range(1, 6):
                swipe_up(0.8)
                shot(f"{name}_{i}")
            back(1.5)
        else:
            note("Settings", f"row '{row}' not found")
    for row in ("App log", "About & disclaimer"):
        if tap_scrolling(row, 2, swipes=3):
            shot("settings_" + re.sub(r"\W+", "_", row.lower()))
            back(1.5)


def player_title(prefix):
    root = dump()
    if root is None:
        return ""
    for n in root.iter("node"):
        t = (n.get("text") or "").strip()
        if t.startswith(prefix):
            return t
    return ""


def show_player_controls():
    """Tap the video (top 16:9 box in portrait, whole screen in landscape) until the controls show."""
    w, h = size()
    y = int(w * 9 / 16 / 2) + 60 if h > w else h // 2
    for _ in range(3):
        if find("More options") is not None:
            return True
        sh("input", "tap", str(w // 2), str(y)); time.sleep(1.2)
    return find("More options") is not None


def journey_series_player():
    """Previous / next episode buttons, the Episodes list and Player options in a series."""
    home()
    if not nav("Series"):
        note("Series player", "menu tab not found"); return
    time.sleep(3)
    if not tap("Space Patrol", 4):
        note("Series player", "series 'Space Patrol' not found"); return
    time.sleep(3)
    tap("Close floating player", 2)   # a mini player left by the earlier journey
    if not tap("Play episode", 8):
        note("Series player", "no Play episode button"); return
    step(f"series episode -> {top_activity()}")
    time.sleep(4)
    if not show_player_controls():
        save_screen("player-no-controls"); note("Series player", f"player controls did not appear ({top_activity()}; player-no-controls.xml)")
    shot("player_series_controls")
    start = player_title("Space Patrol")
    step(f"playing '{start}'")
    show_player_controls()   # they hide after 4 s while video plays
    root = dump()
    if find("Next episode", root) is None or find("Previous episode", root) is None:
        save_screen("player-series"); note("Series player", "Previous / Next episode buttons missing (player-series.xml)")
    else:
        show_player_controls(); tap("Next episode", 7)
        show_player_controls()
        after_next = player_title("Space Patrol")
        step(f"after Next episode: '{after_next}'")
        if not after_next or after_next == start:
            note("Series player", f"Next episode did not change the episode ('{start}' -> '{after_next}')")
        show_player_controls(); tap("Previous episode", 7)
        show_player_controls()
        after_prev = player_title("Space Patrol")
        step(f"after Previous episode: '{after_prev}'")
        if after_prev != start:
            note("Series player", f"Previous episode did not go back ('{after_next}' -> '{after_prev}', expected '{start}')")
    show_player_controls()
    if tap("Episodes", 4):
        shot("player_episodes_sheet")
        if tap("Space Patrol S01E03", 7):
            show_player_controls()
            now = player_title("Space Patrol")
            step(f"picked from Episodes: '{now}'")
            if "E03" not in now:
                note("Series player", f"choosing S01E03 from Episodes played '{now}'")
        else:
            save_screen("episodes-sheet"); note("Series player", "Episodes list did not show S01E03 (episodes-sheet.xml)")
    else:
        note("Series player", "no Episodes button in the player")
    show_player_controls()
    if tap("More options", 2):
        shot("player_options_series")
        swipe_up(0.6); shot("player_options_series_2")
        back(1.2)
    back(3)
    back(2)


def journey_live_extras():
    """Live preview previous / next, Now / Next line, Player options and Go to channel number."""
    home()
    if not nav("Live"):
        note("Live extras", "menu tab not found"); return
    time.sleep(3)
    dismiss_dialogs()
    channel = find_any(playlist_names()[0])
    if channel is None or not tap(channel, 6):
        note("Live extras", "no channel to tune"); return
    if tap("Next channel", 5):
        shot("live_preview_next")
        step("preview Next channel tapped")
    else:
        note("Live extras", "preview has no Next channel button")
    tap("Previous channel", 4)
    if not tap("Open full-screen player", 5):
        note("Live extras", "no full-screen button"); return
    time.sleep(3)
    show_player_controls()
    shot("player_live_controls_2")
    if tap("More options", 2):
        shot("player_options_live")
        if tap("Go to channel number", 2):
            shot("live_number_pad")
            type_text("3", close_keyboard=False)
            tap("Go", 6)
            show_player_controls()
            shot("live_after_number")
            step("went to channel number 3")
        else:
            note("Live extras", "no 'Go to channel number' in Player options")
    back(3)
    back(2)


def journey_other_screens():
    """Downloads, hidden content and the source list, for the visual review."""
    home()
    if tap("My downloads", 3):
        shot("downloads"); back(1.5)
    if tap("App settings", 3):
        shot("settings_from_home")
        back(1.5)
    if tap("What should I watch?", 3):
        shot("what_to_watch"); back(1.5)


def journey_rotation():
    home()
    nav("Live"); time.sleep(3)
    sh("settings", "put", "system", "accelerometer_rotation", "0")
    for r in ("1", "0", "1", "0"):
        sh("settings", "put", "system", "user_rotation", r)
        time.sleep(3)
    step(f"rotated Live TV twice; still on {top_activity()}")
    back(2)


# ---------------------------------------------------------------- crash collection

def crashes():
    log = adb("logcat", "-d", "-b", "crash", timeout=120)
    blocks = re.split(r"(?=FATAL EXCEPTION)", log)
    seen, out = set(), []
    for b in blocks:
        if PKG not in b or "FATAL EXCEPTION" not in b:
            continue
        lines = [re.sub(r"^.*?(?:AndroidRuntime|E )\s*:?\s*", "", l).strip() for l in b.splitlines()]
        lines = [l for l in lines if l]
        exc = next((l for l in lines if re.search(r"(Exception|Error)\b", l) and "FATAL" not in l), "?")
        frame = next((l for l in lines if l.startswith("at com.techgorb")), "")
        key = exc[:120] + frame
        if key in seen:
            continue
        seen.add(key)
        out.append("\n".join(lines[:28]))
    return out


STRICT_LOG = os.path.join(OUT, "strictmode.txt")
_strict_proc = None


def start_strictmode_capture():
    """Record StrictMode lines for the whole run: the log buffer is too small to read them at the end."""
    global _strict_proc
    adb("logcat", "-G", "16M")
    _strict_proc = subprocess.Popen(["adb", "logcat", "-v", "threadtime", "StrictMode:D", "*:S"],
                                    stdout=open(STRICT_LOG, "w"), stderr=subprocess.DEVNULL)


def strictmode():
    """Main-thread disk / database / network work (emulator builds turn StrictMode on)."""
    if _strict_proc is not None:
        _strict_proc.terminate()
    pid = sh("pidof", PKG).strip()
    log = open(STRICT_LOG).read() if os.path.exists(STRICT_LOG) else ""
    places = {}
    for block in re.split(r"(?=\S+ +\S+ +\d+ +\d+ +D StrictMode: StrictMode policy violation)", log):
        if "policy violation" not in block or "com.techgorb" not in block:
            continue
        kind = re.search(r"android\.os\.strictmode\.(\w+)", block)
        frames = re.findall(r"at (com\.techgorb\.[\w.$]+\([\w.]+:\d+\))", block)
        frames = [f for f in frames if ".security.LockGate" not in f] or frames
        if not frames:
            continue
        key = f"{kind.group(1) if kind else 'violation'} at {frames[0]}"
        places[key] = places.get(key, 0) + 1
    return sorted(places.items(), key=lambda kv: -kv[1])


def anrs():
    ev = adb("logcat", "-d", "-b", "events", timeout=120)
    main = adb("logcat", "-d", "-b", "main", timeout=120)
    found = [l.strip() for l in ev.splitlines() if "am_anr" in l and PKG in l]
    found += [l.strip() for l in main.splitlines() if "ANR in " + PKG in l]
    return list(dict.fromkeys(found))


def anr_main_stacks():
    """Main-thread stacks from the system's ANR dumps (needs a rootable emulator image)."""
    adb("root"); time.sleep(4); adb("wait-for-device")
    files = [f for f in sh("ls", "-t", "/data/anr").split() if f]
    stacks = []
    with open(os.path.join(OUT, "anr-traces.txt"), "w") as out:
        for name in files[:4]:
            text = sh("cat", "/data/anr/" + name, timeout=60)
            if PKG not in text:
                continue
            out.write(f"===== {name}\n{text}\n")
            for block in re.findall(r'(?s)Cmd line: ' + re.escape(PKG) + r'\n.*?(?=----- end)', text):
                m = re.search(r'(?s)"main".*?\n\n', block)
                if m:
                    stacks.append("\n".join(m.group(0).strip().splitlines()[:40]))
    return list(dict.fromkeys(stacks))


def run_monkey():
    step(f"monkey: {MONKEY_EVENTS} random events inside the app")
    out = sh("monkey", "-p", PKG, "-s", "4242", "--throttle", "90", "--pct-syskeys", "0", "--pct-appswitch", "4",
             "--pct-trackball", "0", "--pct-flip", "0", "--pct-permission", "0",   # phones have no trackball/flip keyboard
             "--ignore-crashes", "--ignore-timeouts", "--ignore-security-exceptions", "--monitor-native-crashes",
             "-v", str(MONKEY_EVENTS), timeout=3000)
    with open(os.path.join(OUT, "monkey.txt"), "w") as f:
        f.write(out)
    m = re.search(r"Events injected: (\d+)", out)
    step(f"monkey finished: {m.group(1) if m else '?'} events injected")


def main():
    sh("pm", "grant", PKG, "android.permission.POST_NOTIFICATIONS")
    for ime in sh("ime", "list", "-s").split():   # no on-screen keyboard: typing goes straight into fields
        sh("ime", "disable", ime)
    adb("logcat", "-c")
    adb("logcat", "-b", "all", "-c")
    start_strictmode_capture()
    step("launch: " + sh("am", "start", "-W", "-n", HOME_ACTIVITY).strip().replace("\n", " | ")[-160:])
    time.sleep(3)
    dismiss_dialogs()
    shot("welcome")
    if add_source():
        for j in (journey_home_search, journey_live, journey_movies, journey_series, journey_series_player,
                  journey_live_extras, journey_settings, journey_other_screens, journey_rotation):
            try:
                j()
            except Exception as e:   # a broken test step must not hide app crashes
                note(j.__name__, f"test step error: {e}")
    strict = strictmode()
    step(f"StrictMode: {len(strict)} distinct main-thread disk/network places")
    for where, count in strict[:25]:
        note("Main thread", f"{count}× {where}")
    journey_crashes = crashes()
    step(f"crashes during the journeys: {len(journey_crashes)}")
    run_monkey()
    all_crashes = crashes()
    all_anrs = anrs()
    for c in all_crashes:
        note("CRASH", "\n```\n" + c + "\n```")
    for a in all_anrs:
        note("ANR (app froze)", a)
    if all_anrs:
        try:
            for st in anr_main_stacks():
                note("ANR main thread", "\n```\n" + st + "\n```")
        except Exception as e:
            note("ANR main thread", f"could not read ANR dumps: {e}")
    with open(os.path.join(OUT, "report.md"), "w") as f:
        f.write("# Phone robustness test\n\n## Problems\n\n")
        f.write("\n".join(f"- {p}" for p in problems) if problems else "None found.")
        f.write("\n\n## Steps\n" + "\n".join(report) + "\n")
    print(open(os.path.join(OUT, "report.md")).read(), flush=True)


if __name__ == "__main__":
    main()
