# ProBreizh LoRa Bridge V0.2 (prototype terrain)

Android natif indépendant de MeshCore Open.

## Fonctionnalités implémentées
- Recherche et connexion BLE au compagnon MeshCore via service UART `6e400001-b5a3-f393-e0a9-e50e24dcca9e`.
- Initialisation du protocole compagnon (CMD_APP_START).
- Notifications radio `PUSH_CODE_LOG_RX_DATA = 0x88` : RSSI, SNR, empreinte SHA-256 du paquet sans stocker son contenu.
- Association avec la position GPS récente et précise (120 s, 150 m).
- Sauvegarde SQLite avant tout transfert réseau.
- Synchronisation HTTPS par lot vers `POST /v1/measurements` avec Bearer, suppression uniquement après confirmation accepted+duplicates.
- Tentative de synchronisation toutes les 30 secondes tant que l'écran de l'application est ouvert.

## Limites importantes
- **Prototype non testé sur compagnon réel** : vérifier le format exact du RSSI et les permissions Android sur le P200.
- **Ne collecte pas en arrière-plan** : garder l'application ouverte et l'écran allumé pendant les premiers essais. Un service de premier plan reste à développer.
- MeshCore classique/Open doit être déconnecté du compagnon BLE pendant la collecte.
- L'API Coverage doit être exposée en HTTPS via SWAG; son endpoint LAN 8244 n'est pas directement accessible en 4G.
- Le code d'appairage à 6 chiffres n'est **pas encore implémenté**. Le serveur utilise pour l'instant son jeton Bearer existant.
- Aucun jeton ni donnée de localisation réelle dans le dépôt GitHub.

## Compiler
Actions > Build Android APK > Run workflow; télécharger l'artifact `probreizh-lora-bridge-debug` si la compilation est verte.

## Référence protocole
Constantes et commandes vérifiées dans `ProBreizh35/meshcore-open` (branche `dev`), fichiers `lib/connector/meshcore_uuids.dart` et `lib/connector/meshcore_protocol.dart`.
