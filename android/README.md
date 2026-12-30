# Appli Android

Le site en plein écran (Trusted Web Activity : Chrome, avec la même session et les mêmes pages gardées), deux widgets et une notification avec compte à rebours. Android 8 ou plus récent. Rien ne passe par le Play Store.

## Fonctionnement

- **Horaires** : `GET /api/times/<id>` du site, une fois par jour. Environ une semaine est gardée sur le téléphone.
- **Compte à rebours** : `Chronometer` d'Android, qui avance chaque seconde sans réveiller l'appli. Une alarme exacte change la couleur à 45 et 10 min, puis l'horaire visé. Le contour avance toutes les 5 min, seulement si le téléphone est déjà réveillé (`Refresh.kt`).
- **Règles et couleurs** : les mêmes que `public/static/hero.js` et `style.css` du site (`Times.kt`, `Sky.kt`). Si elles changent là-bas, change-les ici.
- **Ville** : celle de l'appli, ou celle choisie en posant un widget.
- **Notification** : désactivée au départ, se règle dans « Widgets et notification » (appui long sur l'icône). Balayée, elle revient à l'horaire suivant.
- **Langues** : celles du site, d'après la langue du téléphone (`res/values-*`).
- **Mise à jour** : l'appli lit `version.json` dans la dernière Release une fois par jour, prévient, télécharge et installe. À la première fois, Android demande d'autoriser Namaz Vakti à installer des applis.

## Publier une version

`.github/workflows/android.yml` teste l'appli à chaque changement. Une fois le changement dans `main`, il publie une Release avec `namaz-vakti.apk`, signé. Adresse fixe : `https://github.com/isko7/namaz-vakti/releases/latest/download/namaz-vakti.apk`.

La signature demande deux secrets GitHub, `ANDROID_KEYSTORE` et `ANDROID_KEYSTORE_PASSWORD`. Le script `outils/creer-cle.ps1` crée la clé sous Windows et les copie un par un. Sans eux, rien n'est publié.

**Garde la clé** : une version signée avec une autre clé ne peut pas remplacer l'appli installée. Son empreinte est aussi dans le `/.well-known/assetlinks.json` du site ; sans elle, la barre d'adresse de Chrome reste visible.

Les Releases de ce dépôt sont réservées à l'appli : elle cherche toujours la plus récente.

## Développement

```bash
export ANDROID_HOME=/chemin/vers/android-sdk   # platforms;android-36, build-tools;36.0.0
./gradlew testDebugUnitTest lintRelease assembleRelease
```

Les tests dessinent les vrais widgets, dans plusieurs langues et tailles : images dans `app/build/rendu`.
