# Namaz Vakti — agent Raspberry Pi

Joue l'ezan aux heures de prière puis l'ezan duası juste après, et les oiseaux au lever du soleil. Des alertes sont jouées 45 et 10 minutes avant chaque ezan et avant le lever du soleil. La salâ peut être jouée le jeudi soir, le vendredi et les soirs de Kandil, avant l'ezan.
Tout se pilote depuis l'interface web hébergée sur Vercel (dépôt `namaz-vakti-frontend`).

L'appli Android (site en plein écran, widgets, notification) est dans [`android/`](android/README.md).

## Fonctionnement

La Raspi n'ouvre aucun port. Toutes les 60 s environ, elle appelle `POST /api/device/sync` avec son jeton :

1. Elle envoie un compte-rendu (dernier MP3 joué, fichiers présents, disque, température, erreurs, fin du log) ainsi que le hash de son manifeste.
2. Le serveur répond « rien de neuf » ou un nouveau manifeste, qui contient les horaires de la semaine, les MP3 avec leur SHA-256, les playlists, les alertes, les commandes et la version de l'agent.
3. La Raspi télécharge seulement les MP3 nouveaux ou modifiés, dans un fichier `.part` renommé uniquement si le checksum est bon. Elle efface les MP3 retirés du manifeste.
4. Elle exécute les commandes (reboot, redémarrage du script, lecture immédiate). Elle joue aussi, à un créneau précis, l'ezan choisi dans le calendrier de l'interface, et la salâ à l'heure calculée par le site. Les identifiants des commandes exécutées sont mémorisés, donc aucune n'est exécutée deux fois.

La Raspi joue toujours depuis sa copie locale. Si le serveur ou Internet tombe, elle continue avec le dernier manifeste, qui contient une semaine d'horaires. Au-delà, elle réutilise les derniers horaires connus.

## Installation

```bash
sudo mkdir -p /etc/namaz-vakti
sudo cp -r pi/* /etc/namaz-vakti/
sudo cp -n /etc/namaz-vakti/namaz-vakti.ini.example /etc/namaz-vakti/namaz-vakti.ini   # ne remplace jamais un .ini existant
sudo nano /etc/namaz-vakti/namaz-vakti.ini   # url + jeton copiés depuis l'interface
sudo cp /etc/namaz-vakti/namaz-vakti.service /etc/systemd/system/
sudo systemctl daemon-reload
sudo systemctl enable --now namaz-vakti.service
journalctl -u namaz-vakti -f
```

**Son sur la prise jack.** À faire si le son sort ailleurs (HDMI) ou si le log affiche « ALSA: Couldn't open audio device » :

1. Repérer la prise jack : elle s'appelle `Headphones` dans la liste.
   ```bash
   aplay -l
   ```
2. Tester la prise jack directement :
   ```bash
   speaker-test -D plughw:Headphones -c 2 -t wav -l 1
   ```
   Si tu entends « Front left, front right » dans l'enceinte branchée sur le jack, c'est la bonne sortie.
3. En faire la sortie par défaut pour tout le système, puis redémarrer l'agent :
   ```bash
   printf 'pcm.!default {\n  type plug\n  slave.pcm "hw:Headphones"\n}\nctl.!default {\n  type hw\n  card Headphones\n}\n' | sudo tee /etc/asound.conf
   ```
   ```bash
   sudo systemctl restart namaz-vakti
   ```

**Son qui grésille au bout de quelques jours.**

1. Mets l'agent à jour (2.0.6 ou plus récent) depuis la page **Agent Raspi** de l'interface. Avant, la sortie audio restait ouverte en permanence et finissait par grésiller. Depuis la 2.0.6, l'agent l'ouvre seulement le temps de la lecture, avec un tampon plus grand.
2. Vérifie l'alimentation : la tuile « Température · alimentation » de la page de la Raspi signale une sous-tension. Sur la Raspi :
   ```bash
   vcgencmd get_throttled
   ```
   `throttled=0x0` : tout va bien. Toute autre valeur (par exemple `0x50005`) signale une sous-tension : la Raspi manque de courant, et le son grésille. Utilise une alimentation suffisante (officielle 5,1 V : 3 A pour une Raspi 4, 2,5 A pour une Raspi 3), et branche le haut-parleur sur un chargeur USB séparé plutôt que sur la Raspi. Ça évite aussi le bourdonnement de « boucle de masse ».
3. Si ça grésille encore, redémarre seulement l'agent, sans redémarrer la Raspi : bouton **Redémarrer le script** dans l'État de la Raspi, ou bien :
   ```bash
   sudo systemctl restart namaz-vakti
   ```
   Le son redevient net : c'est l'agent, signale-le. Il reste sale : c'est l'alimentation ou le haut-parleur. La sortie jack de la Raspi est aussi assez sensible : une petite carte son USB donne un son plus propre.

Dépendances : `python3`, `python3-requests`, `python3-pygame` (déjà présentes sur les Raspis actuelles).

Fichiers locaux :
- `mp3/<catégorie>/` : les MP3 (`sabah`, `aksam`, `ezan`, `dua`, `bird`, `alert10`, `alert45`, `sala`). Une catégorie n'est jamais vidée tant que la bibliothèque en ligne ne contient aucun fichier de cette catégorie.
- `data/manifest.json` et `data/state.json` : dernier manifeste et état (commandes exécutées, rotation, événements déjà joués).
- `namaz-vakti-logs.log` : log avec rotation (1 Mo × 3). La fin du log remonte dans l'interface.

## Migration des Raspis existantes (sans y toucher physiquement)

L'ancien script (1.x) sait encore se mettre à jour depuis `kilinc.fr/namaz-vakti/updates/`. On s'en sert une dernière fois :

1. Déclare chaque Raspi dans l'interface et note son jeton.
2. Dépose le nouveau `namaz-vakti.py` dans `updates/namaz-vakti/namaz-vakti.py` sur OVH.
3. Publie un `update.json` qui écrit la nouvelle config de chaque Raspi (clé = email de la Raspi) et déclenche la mise à jour :
   ```json
   {
     "update": "2.0.0",
     "email-du-pi@exemple.fr": { "SERVER": { "url": "https://namaz-vakti.kilinc.fr", "token": "nvd_..." } },
     "namaz-vakti": true
   }
   ```
4. À 23:50, l'ancien script réécrit `namaz-vakti.ini`, remplace le script et redémarre la Raspi. Au redémarrage, le nouvel agent se synchronise, et la Raspi apparaît « en ligne » dans l'interface.
5. Quand toutes les Raspis sont passées, supprime les identifiants FTP du compte OVH : l'ancien script les contenait en clair (base64).

## Test sans son ni reboot

```bash
NAMAZ_BASE_DIR=/chemin/de/test NAMAZ_DRY_RUN=1 python3 pi/namaz-vakti.py
```
