# Validation M3 avec deux ordinateurs

**Statut : procédure prête ; essai entre deux ordinateurs non réalisé ici.**
Les tests automatiques sur sockets locales ne remplacent pas ce contrôle.

## Prérequis et responsabilités

- M6 termine puis fait valider [#72](https://github.com/Encrypted-LAN-File-Transfer/encrypted-lan-file-transfer/pull/72) :
  création d'identité, export `.pub`, état correct des boutons après échec réseau.
  Ces boutons ne sont pas encore disponibles dans le `develop` utilisé pour
  rédiger cette procédure ; ne pas les considérer comme déjà livrés.
- Les deux ordinateurs utilisent le même commit intégré, Java 21 et le même LAN.
  Relever `git rev-parse HEAD` sur chacun. M1 vérifie la connectivité et les ports.
- Chaque ordinateur possède sa propre identité et sa passphrase. Utiliser un
  dossier de réception réservé à la démonstration et des données synthétiques.
- M5/M6 raccordent le chemin d'identité, le déverrouillage et le runtime.
  Le [contrat de démarrage M3](../crypto/identity-startup.md) donne les API exactes.

## Parcours minimal

| Étape | Action | Résultat attendu |
| --- | --- | --- |
| 1 — Identités | Créer une identité différente sur A et sur B avec le parcours de premier lancement | Un PKCS12 local par ordinateur, deux empreintes distinctes, aucun remplacement automatique |
| 2 — Redémarrage | Fermer puis relancer les applications et charger leurs identités | Même empreinte qu'avant l'arrêt ; aucune nouvelle identité créée |
| 3 — Contacts | Exporter uniquement les `.pub`, les échanger et comparer les empreintes par un canal fiable avant de créer les contacts | A approuve la clé de B, B approuve celle de A ; chaque contact contient l'adresse LAN et le port de l'autre |
| 4 — Transfert | A choisit la fixture ci-dessous ; B accepte vers son dossier de démonstration | Même UUID, fichier publié sur B et état COMPLETED des deux côtés après ACK authentifié |
| 5 — Résultat | Comparer les SHA-256 du fichier synthétique source et du fichier reçu | Taille et SHA-256 identiques ; un historique terminal correspondant sur chaque ordinateur |
| 6 — Échec de démarrage | Essayer une mauvaise passphrase ; vérifier aussi le scénario d'échec du démarrage réseau décrit dans #72 | Erreur visible, aucune régénération d'identité, aucune action d'envoi visant un runtime fermé |

Les empreintes stockées sont les 64 caractères hexadécimaux minuscules renvoyés
par M3 ; l'affichage peut les présenter en majuscules par groupes de quatre.
Comparer la même empreinte complète, en tenant compte de cette présentation.
La présence d'une empreinte dans un message reçu n'est pas une approbation du contact.

Un certificat X.509 entier n'est pas le `.pub` SPKI attendu. Ne jamais transmettre
le fichier `.p12`, la clé privée ou une passphrase au contact.

## Fixture PowerShell sur l'ordinateur A

Ce bloc crée un nouveau dossier de démonstration et un fichier aléatoire d'un peu
plus de 1 Mio : plusieurs chunks et un dernier chunk partiel. Il ne modifie pas
de fichier existant. Conserver le chemin retourné pour le sélectionner dans l'UI.

```powershell
$elanDemoDir = Join-Path $env:TEMP ("elan-demo-" + [guid]::NewGuid().ToString("N"))
New-Item -ItemType Directory -Path $elanDemoDir | Out-Null
$elanFixture = Join-Path $elanDemoDir "fixture.bin"
$elanBytes = New-Object byte[] (1024 * 1024 + 13)
$elanRng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
try { $elanRng.GetBytes($elanBytes) } finally { $elanRng.Dispose() }
$elanOutput = [System.IO.File]::Open($elanFixture, [System.IO.FileMode]::CreateNew)
try { $elanOutput.Write($elanBytes, 0, $elanBytes.Length) } finally { $elanOutput.Dispose() }
Get-FileHash -LiteralPath $elanFixture -Algorithm SHA256
```

Sur B, appliquer `Get-FileHash -Algorithm SHA256` au fichier reçu, avec son chemin
réel passé à `-LiteralPath`. Comparer les deux valeurs. Ce contrôle de démonstration
n'ajoute pas de champ de hash au protocole v1 : les chunks et l'ACK restent ceux
du contrat approuvé.

## Compte rendu à remplir après l'essai

| Élément | Valeur observée |
| --- | --- |
| Date et participants A / B | À renseigner |
| Commit commun et versions Java | À renseigner |
| Deux machines distinctes et connexion LAN utilisée | À renseigner |
| Identités stables après redémarrage et empreintes comparées | NON TESTÉ |
| Taille et SHA-256 de la fixture source / reçue | NON TESTÉ |
| États terminaux et historiques A / B | NON TESTÉ |
| Mauvaise passphrase et échec de démarrage réseau | NON TESTÉ |
| Conclusion et anomalies restantes | NON TESTÉ |

Les captures peuvent montrer les états et les empreintes publiques, jamais les
passphrases, les clés privées ou le contenu de fichiers personnels. Une ligne
« NON TESTÉ » ne devient « RÉUSSI » qu'après observation sur les deux machines.
