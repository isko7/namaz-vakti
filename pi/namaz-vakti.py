"""Namaz Vakti - agent Raspi (Raspberry Pi).

La Raspi n'expose aucun port : elle interroge régulièrement le serveur (Vercel) avec son jeton.
  * Le serveur renvoie un manifeste : horaires de la semaine, MP3 avec leur SHA-256,
    playlists, alertes, commandes en attente, version de l'agent à installer.
  * La Raspi ne télécharge que les MP3 nouveaux ou modifiés (fichier temporaire, renommé
    seulement si le checksum est bon) et efface ceux qui ont disparu du manifeste.
  * Chaque commande a un identifiant unique, mémorisé localement : jamais exécutée deux fois
    (pas de reboot en boucle).
  * Tout est joué depuis la copie locale : si le serveur ou la connexion tombe, la Raspi
    continue avec le dernier manifeste reçu (une semaine d'horaires d'avance).

Configuration : /etc/namaz-vakti/namaz-vakti.ini
    [SERVER]
    url = https://<ton-projet>.vercel.app
    token = nvd_...
"""
import configparser
import hashlib
import json
import logging
import logging.handlers
import os
import random
import re
import shutil
import subprocess
import sys
import threading
import time
from collections import deque
from datetime import date, datetime, timedelta

import requests

AGENT_VERSION = "2.0.8"

BASE_DIR = os.environ.get("NAMAZ_BASE_DIR", "/etc/namaz-vakti")
CONFIG_FILE = os.path.join(BASE_DIR, "namaz-vakti.ini")
DATA_DIR = os.path.join(BASE_DIR, "data")
MP3_DIR = os.path.join(BASE_DIR, "mp3")
LOG_FILE = os.path.join(BASE_DIR, "namaz-vakti-logs.log")
MANIFEST_FILE = os.path.join(DATA_DIR, "manifest.json")
STATE_FILE = os.path.join(DATA_DIR, "state.json")
DRY_RUN = os.environ.get("NAMAZ_DRY_RUN") == "1"  # tests : pas de son, pas de reboot

CATEGORIES = ("sabah", "aksam", "ezan", "dua", "bird", "alert10", "alert45", "iftar", "sala")
PRAYERS = ("fajr", "dhuhr", "asr", "maghrib", "isha")
PRAYER_NAMES = {"fajr": "Imsak", "sunrise": "Güneş", "dhuhr": "Öğle", "asr": "İkindi", "maghrib": "Akşam", "isha": "Yatsı"}
EZAN_CATEGORY = {"fajr": "sabah", "maghrib": "aksam", "dhuhr": "ezan", "asr": "ezan", "isha": "ezan"}
SAFE_NAME = re.compile(r"^[A-Za-z0-9._-]{1,120}$")
EVENT_WINDOW = timedelta(minutes=2)  # un événement raté de moins de 2 min est quand même joué
DEFAULT_POLL = 60
AUDIO_FREQ = 44100
AUDIO_BUFFER = 4096  # ~90 ms : pas de coupure quand la Raspi est occupée (synchro, carte SD)

log = logging.getLogger("namaz-vakti")


class PendingLogLines(logging.Handler):
    """Garde les lignes de log pas encore envoyées au serveur (seules les nouvelles partent à chaque passage)."""

    def __init__(self, maxlen=1000):
        super().__init__()
        self.lines = deque(maxlen=maxlen)
        self.guard = threading.Lock()

    def emit(self, record):
        try:
            line = self.format(record).replace("\x00", "")
        except Exception:  # noqa: BLE001
            return
        with self.guard:
            self.lines.append(line)

    def snapshot(self):
        with self.guard:
            return list(self.lines)

    def drop(self, sent):
        """Retire les lignes envoyées (les plus anciennes), en gardant celles arrivées entre-temps."""
        with self.guard:
            for _ in range(min(len(sent), len(self.lines))):
                self.lines.popleft()


pending_logs = PendingLogLines()


def setup_logging():
    log.setLevel(logging.INFO)
    fmt = logging.Formatter("%(asctime)s - %(message)s", "%Y-%m-%d %H:%M:%S")
    os.makedirs(BASE_DIR, exist_ok=True)
    fh = logging.handlers.RotatingFileHandler(LOG_FILE, maxBytes=1_000_000, backupCount=3, encoding="utf-8")
    fh.setFormatter(fmt)
    sh = logging.StreamHandler(sys.stdout)
    sh.setFormatter(fmt)
    pending_logs.setFormatter(fmt)
    log.addHandler(fh)
    log.addHandler(sh)
    log.addHandler(pending_logs)


# --------------------------------------------------------------------------- utilitaires fichiers

def write_json_atomic(path, data):
    tmp = path + ".tmp"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(data, f, ensure_ascii=False, indent=1)
        f.flush()
        os.fsync(f.fileno())
    os.replace(tmp, path)


def read_json(path, default):
    try:
        with open(path, encoding="utf-8") as f:
            return json.load(f)
    except (OSError, ValueError):
        return default


_sha_cache = {}


def file_sha256(path):
    """SHA-256 d'un fichier local, mis en cache tant que taille et date ne changent pas."""
    try:
        st = os.stat(path)
    except OSError:
        return None
    key = (path, st.st_size, st.st_mtime_ns)
    if key not in _sha_cache:
        h = hashlib.sha256()
        with open(path, "rb") as f:
            for chunk in iter(lambda: f.read(65536), b""):
                h.update(chunk)
        _sha_cache[key] = h.hexdigest()
    return _sha_cache[key]


# --------------------------------------------------------------------------- lecture audio

class Player:
    """Lecture des MP3. La sortie audio n'est ouverte que le temps de la lecture, puis refermée :
    laissée ouverte des jours entiers, la sortie jack de la Raspi finit par grésiller."""

    def play(self, path, repeat=1):
        note = power_note()
        log.info(f"Lecture : {path}" + (f" ×{repeat}" if repeat > 1 else "") + (f" ({note})" if note else ""))
        if DRY_RUN:
            return
        os.environ.setdefault("SDL_AUDIODRIVER", "alsa")  # service système : ALSA directement, sans serveur de son
        import pygame
        mixer = pygame.mixer
        try:
            mixer.init(frequency=AUDIO_FREQ, size=-16, channels=2, buffer=AUDIO_BUFFER)
            clock = pygame.time.Clock()
            for _ in range(repeat):
                mixer.music.load(path)
                try:
                    mixer.music.play(fade_ms=150)  # départ en fondu : pas de « clic » à l'ouverture
                except TypeError:                   # pygame 1.9 : pas de fondu
                    mixer.music.play()
                while mixer.music.get_busy():
                    clock.tick(10)
        except Exception as e:  # noqa: BLE001 - un problème audio ne doit jamais arrêter l'agent
            log.info(f"Erreur audio : {e}")
            raise
        finally:
            try:
                mixer.quit()  # ferme la sortie audio jusqu'à la prochaine lecture
            except Exception:  # noqa: BLE001
                pass


# --------------------------------------------------------------------------- santé de la Raspi

def throttled_flags():
    """Indicateurs du firmware (vcgencmd get_throttled) : sous-tension, fréquence bridée, surchauffe.
    0 = rien à signaler ; None = inconnu (pas une Raspberry Pi, ou outil absent)."""
    try:
        with open("/sys/devices/platform/soc/soc:firmware/get_throttled") as f:
            return int(f.read().strip(), 16)
    except (OSError, ValueError):
        pass
    try:
        out = subprocess.run(["vcgencmd", "get_throttled"], capture_output=True, text=True, timeout=3).stdout
        return int(out.strip().split("=", 1)[1], 16)
    except Exception:  # noqa: BLE001
        return None


def power_note():
    """Résumé lisible des problèmes d'alimentation (vide si tout va bien)."""
    t = throttled_flags()
    if not t:
        return ""
    if t & 0x1:
        return f"sous-tension en ce moment (0x{t:x})"
    if t & 0x10000:
        return f"sous-tension détectée depuis le démarrage (0x{t:x})"
    return f"Raspi bridée (chaleur ou fréquence, 0x{t:x})"


def memory_info():
    """Mémoire disponible de la Raspi et mémoire utilisée par l'agent, en Mo."""
    out = {}
    try:
        with open("/proc/meminfo") as f:
            for line in f:
                if line.startswith("MemAvailable:"):
                    out["mem_available_mb"] = int(line.split()[1]) // 1024
    except (OSError, ValueError):
        pass
    try:
        with open("/proc/self/status") as f:
            for line in f:
                if line.startswith("VmRSS:"):
                    out["agent_rss_mb"] = round(int(line.split()[1]) / 1024, 1)
    except (OSError, ValueError):
        pass
    return out


# --------------------------------------------------------------------------- agent

class Agent:
    def __init__(self):
        cfg = configparser.ConfigParser()
        cfg.read(CONFIG_FILE)
        self.server = cfg.get("SERVER", "url", fallback="").rstrip("/")
        self.token = cfg.get("SERVER", "token", fallback="")
        os.makedirs(DATA_DIR, exist_ok=True)

        self.lock = threading.RLock()
        self.manifest = read_json(MANIFEST_FILE, None)
        state = read_json(STATE_FILE, {})
        self.manifest_hash = state.get("manifest_hash")
        self.executed = state.get("executed", [])          # ids de commandes déjà traitées
        self.pending_acks = state.get("pending_acks", [])  # comptes-rendus de commandes à envoyer
        self.rotation = state.get("rotation", {})          # index de rotation par catégorie
        self.fired = state.get("fired", {})                # {date: [clés d'événements déjà joués]}
        self.last_played = state.get("last_played")
        self.last_update_attempt = state.get("last_update_attempt", {})

        self.errors = deque(maxlen=10)
        self.play_queue = deque()
        self.restart_requested = False
        self.player = Player()
        self.sync_failures = 0
        self.last_busy = 0.0  # durée du dernier passage de la boucle, lectures comprises (secondes)
        self.stop = threading.Event()

    # ----------------------------------------------------------------- état persistant

    def save_state(self):
        with self.lock:
            today = date.today().isoformat()
            self.fired = {d: v for d, v in self.fired.items() if d >= (date.today() - timedelta(days=1)).isoformat()}
            write_json_atomic(STATE_FILE, {
                "manifest_hash": self.manifest_hash,
                "executed": self.executed[-100:],
                "pending_acks": self.pending_acks[-50:],
                "rotation": self.rotation,
                "fired": self.fired,
                "last_played": self.last_played,
                "last_update_attempt": self.last_update_attempt,
                "saved_on": today,
            })

    def error(self, msg):
        log.info(msg)
        self.errors.append(f"{datetime.now():%d/%m %H:%M} {msg}")

    def ack(self, command_id, ok, result=""):
        with self.lock:
            if command_id not in self.executed:
                self.executed.append(command_id)
            self.pending_acks.append({"id": command_id, "status": "done" if ok else "failed",
                                      "result": result, "at": datetime.now().astimezone().isoformat()})
        self.save_state()

    # ----------------------------------------------------------------- horaires

    def times_for(self, day):
        """Horaires du jour ; à défaut (hors ligne depuis plus d'une semaine), les derniers connus."""
        entries = (self.manifest or {}).get("prayer_times") or []
        iso = day.isoformat()
        for e in entries:
            if e.get("date") == iso:
                return e, False
        past = [e for e in entries if e.get("date", "") < iso]
        if past:
            return past[-1], True
        return None, True

    def events_for(self, day):
        times, _ = self.times_for(day)
        if not times:
            return []
        alerts = (self.manifest or {}).get("alerts") or {}
        events = []

        def at(hhmm, minus=0):
            h, m = (int(x) for x in hhmm.split(":")[:2])
            return datetime.combine(day, datetime.min.time()).replace(hour=h, minute=m) - timedelta(minutes=minus)

        # Alertes avant chaque ezan, et avant le lever du soleil (fin du temps de la prière du matin).
        for p in PRAYERS + ("sunrise",):
            if not times.get(p):
                continue
            events.append((at(times[p]), "bird" if p == "sunrise" else "ezan", p))
            if alerts.get("alert10", True):
                events.append((at(times[p], 10), "alert10", p))
            if alerts.get("alert45", True):
                events.append((at(times[p], 45), "alert45", p))
        # Salâs (jeudi soir, vendredi, soirs de Kandil) : le site donne la date et l'heure, bien avant l'ezan.
        for s in (self.manifest or {}).get("salas") or []:
            if s.get("date") == day.isoformat() and s.get("prayer") in PRAYERS:
                try:
                    events.append((at(s["time"]), "sala", s["prayer"]))
                except (KeyError, ValueError, AttributeError):
                    log.info(f"Salâ illisible, ignorée : {s}")  # ne doit jamais empêcher un ezan
        return sorted(events)

    # ----------------------------------------------------------------- fichiers

    def local_path(self, f):
        return os.path.join(MP3_DIR, f["category"], f["name"])

    def manifest_files(self):
        out = []
        for f in (self.manifest or {}).get("files") or []:
            if f.get("category") in CATEGORIES and SAFE_NAME.match(f.get("name", "")) and not f["name"].startswith("."):
                out.append(f)
        return out

    def file_ok(self, f):
        return file_sha256(self.local_path(f)) == f["sha256"]

    def download(self, f):
        path = self.local_path(f)
        os.makedirs(os.path.dirname(path), exist_ok=True)
        tmp = path + ".part"
        h = hashlib.sha256()
        try:
            with requests.get(f["url"], stream=True, timeout=(10, 60)) as r:
                r.raise_for_status()
                with open(tmp, "wb") as out:
                    for chunk in r.iter_content(65536):
                        h.update(chunk)
                        out.write(chunk)
                    out.flush()
                    os.fsync(out.fileno())
            if h.hexdigest() != f["sha256"]:
                raise ValueError("checksum différent du manifeste")
            os.replace(tmp, path)
            log.info(f"Téléchargé : {f['category']}/{f['name']}")
            return True
        except Exception as e:  # noqa: BLE001
            self.error(f"Échec téléchargement {f['category']}/{f['name']} : {e}")
            try:
                os.remove(tmp)
            except OSError:
                pass
            return False

    def sync_files(self):
        files = self.manifest_files()
        for f in files:
            if self.stop.is_set():
                return
            if not self.file_ok(f):
                self.download(f)
        # Suppression : seulement dans les catégories que le serveur gère (au moins un fichier),
        # pour ne jamais vider un dossier d'origine tant que la bibliothèque en ligne est vide.
        wanted = {}
        for f in files:
            wanted.setdefault(f["category"], set()).add(f["name"])
        for cat in CATEGORIES:
            folder = os.path.join(MP3_DIR, cat)
            if not os.path.isdir(folder):
                continue
            for name in os.listdir(folder):
                path = os.path.join(folder, name)
                if not os.path.isfile(path):
                    continue
                if name.endswith(".part") or (cat in wanted and name not in wanted[cat]):
                    try:
                        os.remove(path)
                        log.info(f"Supprimé : {cat}/{name}")
                    except OSError as e:
                        self.error(f"Suppression impossible {cat}/{name} : {e}")

    def present_ids(self):
        return [f["id"] for f in self.manifest_files() if self.file_ok(f)]

    # ----------------------------------------------------------------- commandes

    def process_commands(self):
        for c in (self.manifest or {}).get("commands") or []:
            cid = c.get("id")
            with self.lock:
                if not cid or cid in self.executed:
                    continue
            ctype = c.get("type")
            payload = c.get("payload") or {}
            log.info(f"Commande reçue : {ctype} {payload or ''} ({cid})")
            if ctype == "reboot":
                self.ack(cid, True, "redémarrage de la Raspi")
                self.try_sync_once()  # envoie l'accusé avant de redémarrer si possible
                self.reboot()
            elif ctype == "restart":
                self.ack(cid, True, "redémarrage du script")
                self.try_sync_once()
                self.restart_requested = True
            elif ctype == "play_next":
                self.ack(cid, False, "commande supprimée : le MP3 forcé au prochain ezan n'existe plus")
            elif ctype == "play_now":
                with self.lock:
                    self.executed.append(cid)
                self.save_state()
                self.play_queue.append((cid, payload.get("audio_id")))
            else:
                self.ack(cid, False, f"commande inconnue : {ctype}")

    def reboot(self):
        log.info("-------> REBOOT <-------")
        if DRY_RUN:
            return
        subprocess.call(["systemctl", "reboot"])
        time.sleep(30)
        subprocess.call(["reboot"])

    # ----------------------------------------------------------------- mise à jour de l'agent

    def check_agent_update(self):
        rel = (self.manifest or {}).get("agent")
        if not rel or rel.get("version") == AGENT_VERSION:
            return
        last = self.last_update_attempt
        if last.get("sha256") == rel["sha256"] and time.time() - last.get("at", 0) < 6 * 3600:
            return  # déjà tenté récemment : pas de boucle de mise à jour
        self.last_update_attempt = {"sha256": rel["sha256"], "at": time.time()}
        self.save_state()
        log.info(f"Mise à jour de l'agent {AGENT_VERSION} -> {rel['version']}")
        try:
            r = requests.get(rel["url"], timeout=(10, 60))
            r.raise_for_status()
            code = r.content
            if hashlib.sha256(code).hexdigest() != rel["sha256"]:
                raise ValueError("checksum invalide")
            compile(code, "namaz-vakti.py", "exec")  # refuse un script qui ne compile pas
            me = os.path.abspath(__file__)
            shutil.copy2(me, me + ".bak")
            with open(me + ".new", "wb") as f:
                f.write(code)
            os.replace(me + ".new", me)
            log.info(f"Agent {rel['version']} installé (ancienne version : {me}.bak), redémarrage")
            self.restart_requested = True
        except Exception as e:  # noqa: BLE001
            self.error(f"Mise à jour de l'agent échouée : {e}")

    # ----------------------------------------------------------------- synchronisation

    def status(self):
        today = date.today()
        times, stale = self.times_for(today)
        now = datetime.now()
        upcoming = [e for e in self.events_for(today) + self.events_for(today + timedelta(days=1)) if e[0] > now]
        status = {
            "last_played": self.last_played,
            "today_times": {k: times[k] for k in ("fajr", "sunrise", "dhuhr", "asr", "maghrib", "isha") if k in times} if times else None,
            "times_stale": stale,
            "next_event": self.describe_event(upcoming[0]) if upcoming else None,
            "files_present": self.present_ids(),
            # Position dans la rotation (prochain index par catégorie) : l'interface en déduit
            # quel ezan sera joué à chaque créneau à venir.
            "rotation": dict(self.rotation),
            "errors": list(self.errors),
        }
        try:
            status["disk_free"] = shutil.disk_usage(BASE_DIR).free
        except OSError:
            pass
        try:
            with open("/proc/uptime") as f:
                status["uptime"] = int(float(f.read().split()[0]))
        except (OSError, ValueError):
            pass
        try:
            with open("/sys/class/thermal/thermal_zone0/temp") as f:
                status["cpu_temp"] = round(int(f.read()) / 1000, 1)
        except (OSError, ValueError):
            pass
        status["throttled"] = throttled_flags()  # sous-tension / bridage : son qui grésille, Raspi instable
        try:
            status["load"] = round(os.getloadavg()[0], 2)
        except OSError:
            pass
        status.update(memory_info())
        return status

    def describe_event(self, event):
        at, kind, prayer = event
        out = {"event": f"{kind} {PRAYER_NAMES.get(prayer, prayer)}", "at": at.astimezone().isoformat()}
        if kind == "ezan":
            slot = self.scheduled_for(at.date(), prayer)
            if slot:
                out["file"] = f"{slot.get('name')} (choisi)"
        return out

    def sync_once(self):
        with self.lock:
            acks = list(self.pending_acks)
        status = self.status()
        new_lines = pending_logs.snapshot()
        status["log_new"] = new_lines
        body = {"manifest_hash": self.manifest_hash, "agent_version": AGENT_VERSION,
                "acks": acks, "status": status}
        r = requests.post(f"{self.server}/api/device/sync", json=body, timeout=(10, 30),
                          headers={"Authorization": f"Bearer {self.token}"})
        if r.status_code == 401:
            raise RuntimeError("jeton refusé par le serveur (révoqué ou incorrect)")
        r.raise_for_status()
        data = r.json()
        pending_logs.drop(new_lines)
        with self.lock:
            sent = {a["id"] for a in acks}
            self.pending_acks = [a for a in self.pending_acks if a["id"] not in sent]
            if data.get("changed"):
                self.manifest = data["manifest"]
                self.manifest_hash = data["manifest_hash"]
                write_json_atomic(MANIFEST_FILE, self.manifest)
                log.info(f"Nouveau manifeste reçu ({self.manifest_hash[:12]})")
        self.save_state()
        return data.get("changed", False)

    def try_sync_once(self):
        try:
            self.sync_once()
        except Exception:  # noqa: BLE001
            pass

    def sync_loop(self):
        while not self.stop.is_set():
            try:
                changed = self.sync_once()
                if self.sync_failures:
                    log.info("Connexion au serveur rétablie")
                self.sync_failures = 0
                if changed or not all(self.file_ok(f) for f in self.manifest_files()):
                    self.sync_files()
                self.process_commands()
                self.check_agent_update()
                if changed:
                    self.try_sync_once()  # remonte tout de suite les fichiers présents / commandes traitées
            except Exception as e:  # noqa: BLE001
                self.sync_failures += 1
                if self.sync_failures == 1 or self.sync_failures % 30 == 0:
                    self.error(f"Synchronisation impossible ({self.sync_failures}x) : {e}")
            interval = int((self.manifest or {}).get("poll_interval") or DEFAULT_POLL)
            self.stop.wait(max(15, min(interval, 900)))

    # ----------------------------------------------------------------- lecture programmée

    def playable(self, category):
        """Fichiers de la playlist présents localement ; à défaut, le contenu du dossier."""
        by_id = {f["id"]: f for f in self.manifest_files()}
        ids = ((self.manifest or {}).get("playlists") or {}).get(category) or []
        files = [self.local_path(by_id[i]) for i in ids if i in by_id and self.file_ok(by_id[i])]
        if files:
            return files
        folder = os.path.join(MP3_DIR, category)
        try:
            return [os.path.join(folder, n) for n in sorted(os.listdir(folder)) if n.lower().endswith(".mp3")]
        except OSError:
            return []

    def dua_files(self):
        """MP3 actifs de l'ezan duası, présents sur la Raspi. Contrairement aux ezans, pas de repli sur le
        contenu du dossier : si tout est désactivé dans l'interface, rien n'est lu après l'ezan."""
        if not ((self.manifest or {}).get("after_ezan") or {}).get("dua"):
            return []
        by_id = {f["id"]: f for f in self.manifest_files()}
        wanted = [by_id[i] for i in ((self.manifest.get("playlists") or {}).get("dua") or []) if i in by_id]
        ready = [self.local_path(f) for f in wanted if self.file_ok(f)]
        if wanted and not ready:
            self.error("Ezan duası pas encore téléchargée")
        return ready

    def audio_path(self, audio_id):
        for f in self.manifest_files():
            if f["id"] == audio_id and self.file_ok(f):
                return self.local_path(f)
        return None

    def play(self, path, event, repeat=1, remember=True):
        """Joue un MP3. remember=False : lu à la suite d'un ezan, qui reste le « dernier joué » de l'interface."""
        try:
            self.player.play(path, repeat=repeat)
        except Exception:  # noqa: BLE001
            self.error(f"Lecture impossible : {os.path.basename(path)}")
            return False
        if not remember:
            return True
        with self.lock:
            self.last_played = {"file": os.path.basename(path), "event": event,
                                "at": datetime.now().astimezone().isoformat()}
        self.save_state()
        return True

    def scheduled_for(self, day, prayer):
        """Ezan choisi dans l'interface pour ce créneau (jour + prière), sinon None."""
        iso = day.isoformat()
        for s in (self.manifest or {}).get("scheduled") or []:
            if s.get("date") == iso and s.get("prayer") == prayer:
                return s
        return None

    def special_for(self, day, prayer):
        """Ancien format du site : son à jouer juste avant cet ezan (iftar, salâ de Kandil).
        Un site à jour envoie « salas » (voir events_for) ; il ne garde « specials » que pour les agents <= 2.0.7."""
        if "salas" in (self.manifest or {}):
            return None
        iso = day.isoformat()
        for s in (self.manifest or {}).get("specials") or []:
            if s.get("date") == iso and s.get("prayer") == prayer and s.get("category") in CATEGORIES:
                return s
        return None

    def play_ezan(self, path, event, label):
        """Un ezan, puis l'ezan duası juste après (s'il a bien été joué)."""
        if not self.play(path, event):
            return
        duas = self.dua_files()
        if duas:
            log.info(f"{label} : ezan duası après l'ezan")
            self.play(random.choice(duas), f"dua {label}", remember=False)

    def fire(self, kind, prayer, day=None):
        label = PRAYER_NAMES.get(prayer, prayer)
        if kind == "ezan":
            category = EZAN_CATEGORY[prayer]
            special = self.special_for(day or date.today(), prayer)
            if special:
                extra = self.playable(special["category"])
                what = "Son d'iftar" if special["category"] == "iftar" else f"Salâ ({special.get('name') or 'Kandil'})"
                if extra:
                    log.info(f"{label} : {what} avant l'ezan")
                    self.play(random.choice(extra), f"{special['category']} {label}")
                else:
                    self.error(f"{what} prévu mais aucun MP3 dans la catégorie {special['category']}")
            slot = self.scheduled_for(day or date.today(), prayer)
            if slot:
                path = self.audio_path(slot.get("audio_id"))
                if path:
                    log.info(f"{label} : ezan choisi pour ce créneau {slot.get('name')}")
                    self.play_ezan(path, f"Ezan {label} (choisi)", label)
                    return
                self.error(f"Ezan choisi {slot.get('name')} absent de la Raspi, ezan prévu joué à la place")
            files = self.playable(category)
            if not files:
                self.error(f"Aucun MP3 disponible pour {category}")
                return
            idx = self.rotation.get(category, 0) % len(files)
            self.rotation[category] = (idx + 1) % len(files)
            self.play_ezan(files[idx], f"Ezan {label}", label)
        else:
            files = self.playable(kind)
            if not files:
                self.error(f"Aucun MP3 disponible pour {kind}")
                return
            repeat = 3 if kind == "bird" else 1
            self.play(random.choice(files), f"{kind} {label}", repeat=repeat)

    def scheduler_tick(self):
        now = datetime.now()
        # Ezan dont l'heure est passée pendant une longue lecture (salâ, lecture à la demande) : joué dès la fin.
        ezan_window = EVENT_WINDOW + timedelta(seconds=self.last_busy)
        for day in (now.date() - timedelta(days=1), now.date()):
            for at, kind, prayer in self.events_for(day):
                if not (at <= now <= at + (ezan_window if kind == "ezan" else EVENT_WINDOW)):
                    continue
                key = f"{kind}:{prayer}"
                done = self.fired.setdefault(at.date().isoformat(), [])
                if key in done:
                    continue
                done.append(key)  # noté avant de jouer : jamais rejoué même après un redémarrage
                self.save_state()
                self.fire(kind, prayer, at.date())
        while self.play_queue:
            cid, audio_id = self.play_queue.popleft()
            path = self.audio_path(audio_id)
            if path and self.play(path, "Lecture à la demande"):
                self.ack(cid, True, "joué")
            else:
                self.ack(cid, False, "fichier absent de la Raspi" if not path else "erreur de lecture")

    def run(self):
        log.info(f"Démarrage de l'agent {AGENT_VERSION} (serveur : {self.server or 'non configuré'})")
        if not self.server or not self.token:
            log.info(f"[SERVER] url/token manquants dans {CONFIG_FILE} : lecture locale uniquement")
        else:
            threading.Thread(target=self.sync_loop, daemon=True).start()
        while not self.restart_requested:
            started = time.monotonic()  # pas l'horloge système : elle peut sauter de plusieurs heures au démarrage
            try:
                self.scheduler_tick()
            except Exception as e:  # noqa: BLE001
                self.error(f"Erreur dans la boucle principale : {e}")
            self.last_busy = time.monotonic() - started
            time.sleep(5)
        self.stop.set()
        self.save_state()
        log.info("Redémarrage du script")
        if not DRY_RUN:
            os.execv(sys.executable, [sys.executable, os.path.abspath(__file__)] + sys.argv[1:])


if __name__ == "__main__":
    setup_logging()
    Agent().run()
