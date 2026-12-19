# ProBreizh LoRa Bridge

Application Android native indépendante destinée à relier un compagnon MeshCore à l'API ProBreizh Coverage.

## Objectifs
- Bluetooth LE vers le compagnon MeshCore, sans dépendance à MeshCore Open.
- GPS Android associé aux événements radio effectivement décodés.
- File d'attente SQLite persistante avant transmission.
- Synchronisation HTTPS avec accusé de réception et déduplication par event_id.
- Aucun message privé, contact ou clé radio envoyé au serveur.

## État
**Socle de projet Android initial. La réception MeshCore BLE n'est pas encore implémentée ni validée. Aucun APK fonctionnel de collecte n'est disponible à ce stade.**

Le backend existant accepte POST /v1/measurements avec Authorization: Bearer et un tableau measurements. La future procédure d'appairage court doit être implémentée sur le serveur avant utilisation.

## Compilation
GitHub Actions > Build Android APK > Run workflow. L'APK de compilation sera disponible comme artifact du workflow si la compilation réussit.

## Sécurité
Ne jamais committer de token, de code d'appairage, de certificat privé ou de données GPS réelles.
