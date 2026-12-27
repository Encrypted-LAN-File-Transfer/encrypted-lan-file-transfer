# Crypto M3 : état des livrables et guide d'intégration

État au 27 décembre 2026. Ce README décrit le code disponible, pas un transfert
réseau complet déjà opérationnel. Les formats v1 approuvés sont détaillés
dans le [contrat M3/M4/M2/M7](../integration/m3-crypto-contract-proposal.md).

## 1. Les classes et leur utilité

Les fichiers Crypto sont dans `src/main/java/com/encryptedlan/crypto`.
Le header et son authentification sont dans `com.encryptedlan.transfer.protocol` :
cette couche peut utiliser Crypto et les règles de transfert, sans créer de
dépendance inverse de Crypto vers le réseau ou le transfert.

| Classe | Pourquoi elle existe | État |
| --- | --- | --- |
| `CryptoException` | Signaler un échec cryptographique et conserver sa cause technique | Implémentée et testée |
| `KeyPairManager` | Créer l'identité RSA-3072 avec son certificat local et son PKCS12 protégé, importer/exporter la clé publique, sauvegarder/recharger l'identité | API de premier lancement `createIdentity` ajoutée ; voir le guide ci-dessous |
| `Fingerprint` | Identifier une clé publique par son SHA-256 et l'afficher en majuscules par groupes de quatre | Implémenté et testé |
| `Identity` | Réunir les clés publique/privée RSA-3072 correspondantes et leur empreinte | Implémentée et testée |
| `SignatureUtil` | Signer des octets avec la clé privée et vérifier avec la clé publique | Implémenté et testé |
| `TransferHeader` | Conserver les métadonnées immuables et exposer `toSignedBytes()` | Implémenté et testé ; format v1 approuvé |
| `TransferHeaderCodec` | Encoder/décoder exactement ces métadonnées, avec des limites strictes | Implémenté et testé ; format v1 approuvé |
| `RsaOaepKeyWrapper` | Protéger la clé AES pour le destinataire et la récupérer avec sa clé privée | Implémenté et testé ; SHA-256/MGF1-SHA256/label vide approuvés pour la v1 |
| `TransferReplayGuard` | Refuser les timestamps hors fenêtre et les UUID déjà acceptés | Implémenté et testé ; cache perdu au redémarrage, limite v1 acceptée |
| `TransferHeaderAuthenticator` | Vérifier l'expéditeur attendu, le destinataire, la signature et le rejeu | Implémenté et testé ; adaptateur réseau M7 dans #64 |
| `FinalAckAuthenticator` | Authentifier la confirmation finale et reconnaître ses doublons | Implémenté et testé ; format v1 approuvé, adaptateurs M7 dans #64/#65 |

« Implémenté et testé » ne signifie pas encore « relu, approuvé et fusionné ».
La définition de fin du plan d'équipe demande également ces validations. #39 est
maintenant fusionnée dans `develop` ; les accords M2/M3/M4/M7 sont référencés dans
le contrat. Sur la base `f3527b2` inspectée le 27 décembre, #48 (historique), #66
(codecs M2), #64 (réception réseau) et #65 (envoi réseau) sont aussi fusionnées.
Le wiring JavaFX n'est pas validé par ces fusions.

## 2. Les concepts à expliquer pendant la présentation

1. **Identité RSA** : la clé publique est partageable ; la clé privée reste locale.
   RSA-3072 sert ici à signer et à protéger une petite clé AES, pas à chiffrer
   directement les gros fichiers.
2. **Empreinte** : SHA-256 de l'encodage de la clé publique. Comparer cette empreinte
   avec la personne par un canal déjà fiable permet de vérifier la clé importée.
   Une empreinte affichée par une connexion inconnue ne suffit pas à lui faire confiance.
3. **Signature** : `SHA256withRSA` lie les métadonnées à la clé de l'expéditeur.
   Elle ne cache pas le nom ou la taille du fichier. Une signature valide ne
   remplace pas la vérification préalable de l'identité du contact.
4. **Encodage canonique** : les deux ordinateurs doivent signer/vérifier exactement
   les mêmes octets. `header.toSignedBytes()` fournit ces octets dans le format
   v1 approuvé. Modifier le tableau retourné ne modifie pas le header.
5. **Clé de session** : une nouvelle clé AES-256 pour chaque transfert ; RSA-OAEP
   l'enveloppe pour le destinataire. M4 utilise ensuite AES-GCM pour les chunks.
6. **Publication puis ACK** : M7 publie seulement les données authentifiées et
   complètes. L'émetteur attend ensuite un ACK authentifié avant son état COMPLETED.

## 3. Parcours d'intégration pour M7

La façade de chunks reste celle de Norhane : `CryptoService` / `CryptoServiceImpl`.
Les helpers M3 ne créent ni deuxième gestionnaire de sessions ni lecteur réseau.

Les méthodes publiques d'import/export de `KeyPairManager` appliquent aussi le
profil RSA-3072. Une clé RSA d'une autre taille ou d'un autre algorithme est
refusée. L'export exige un encodage X.509 disponible et échoue avant de créer le
fichier si la clé locale n'est pas exportable. L'import invalide lève
`CryptoException` ; une clé locale inadaptée à l'export lève `IllegalArgumentException`.
Ces règles concernent les helpers M3 : les importeurs distincts du module de
contacts M5 ne sont pas modifiés par ce correctif.

L'import M3 limite aussi les fichiers `.pub` à **16 Kio**, commentaires et espaces
compris, et le texte Base64 direct à 16 384 caractères. La lecture s'arrête après
16 385 octets au maximum pour détecter un dépassement sans charger tout le fichier.
L'UTF-8 invalide reste refusé. Cette limite locale ne modifie pas les formats réseau.

### Avant la réception

- Au premier lancement confirmé par l'utilisateur, appeler
  `KeyPairManager.createIdentity(path, passphrase)` hors du thread JavaFX.
  La méthode crée la clé, son certificat X.509 auto-signé et le PKCS12 protégé,
  puis retourne l'identité utilisable. Elle ne remplace jamais un fichier existant.
  Voir le [contrat de démarrage M5/M6](identity-startup.md).
- Charger l'identité locale avec `KeyPairManager.loadIdentity(path, passphrase)`.
  Le chargement ne crée ni ne remplace une identité en cas d'erreur.
- Récupérer la clé du contact attendu depuis une source de confiance. M5 expose
  `ContactService.findByFingerprint(String)` ; une empreinte reçue sert au routage,
  jamais à approuver automatiquement un nouveau contact. L'association au peer
  attendu et à la connexion reste à la charge du coordinateur M7.
- Conserver un seul `TransferReplayGuard` partagé entre les connexions du récepteur.
  La fenêtre temporelle et la capacité sont configurées par l'application.

### Offre et chunks

1. Vérifier l'offre avec `TransferHeaderAuthenticator.verify(payload,
   trustedSender, localIdentity, replayGuard)`. Une simple opération `decode`
   ne prouve aucune authenticité.
2. Après cette vérification, déballer `header.wrappedKey()` avec
   `RsaOaepKeyWrapper.unwrapKey(..., localIdentity.privateKey())`, en utilisant
   les paramètres OAEP approuvés : SHA-256, MGF1-SHA256 et label vide. Ces paramètres
   sont fixés localement ; aucun repli automatique sur d'autres paramètres.
3. Initialiser la façade M4 avec `initContext(header.transferId(), aesKey,
   header.noncePrefix(), header.fileSize(), header.chunkSize())`.
4. Gérer l'accord de l'utilisateur et l'ouverture du fichier côté M7.
5. Pour chaque message de la bonne connexion et du bon transfert, appeler
   `decryptChunk(id, index, ciphertextAndTag)` avant `receiveChunk(index, plain)`.
   M7 vérifie l'ordre, les tailles et les états.
6. Sur échec, arrêter la réception, fermer/nettoyer le fichier temporaire et
   appeler `removeContext(id)`. Ne pas continuer avec les chunks suivants.

### Fin et nettoyage

1. Après réception complète, attendre le retour réussi de la publication M7.
2. Seulement ensuite appeler `createAfterPublication()` sur l'unique
   `FinalAckAuthenticator.forReceiver(header, aesKey)` du transfert.
3. Une seconde création sur le même objet retourne les octets mis en cache.
   Ne pas recréer un objet d'ACK et ne pas republier le fichier à chaque doublon.
   La v1 ne prévoit aucune reprise automatique après déconnexion.
4. L'émetteur utilise `FinalAckAuthenticator.forSender(header, aesKey)` :
   `verify(payload)` retourne `true` une seule fois, puis `false` pour un doublon
   identique déjà authentifié. Un ACK invalide lève `CryptoException`.
5. Fermer les objets d'ACK et retirer les contextes à la fermeture de la connexion.
   Un listener terminal générique ne doit pas supprimer
   la clé avant la création de l'ACK. Un ACK perdu ne supprime pas le fichier publié.

La classe d'ACK ne peut pas prouver elle-même la publication sur disque : cet
ordre d'appels est une responsabilité explicite de M7.

La politique v1 fixe une minute sans progression après acceptation, y compris
pendant l'attente de l'ACK. Une minuterie indépendante contrôle ce délai ; les
octets d'une trame partielle ne le repoussent pas. Sans ACK valide avant
expiration/fermeture : émetteur FAILED, connexion fermée, contextes libérés et
fichier publié conservé côté récepteur. Un ACK déjà validé maintient COMPLETED.

## 4. Exemple exécutable déjà testé

Depuis la racine du dépôt, dans le terminal PowerShell de VS Code :

```powershell
mvn -B "-Dtest=TransferHeaderTest,FinalAckAuthenticatorTest,SignedTransferIntegrationTest" test
```

Ces 13 tests couvrent les octets de référence, le parsing strict, les altérations,
les identités erronées, le rejeu et l'ACK. `SignedTransferIntegrationTest` fournit
le parcours complet **en mémoire** : framing M2, signature, récupération de la
clé AES, chunks M4, publication M7 et ACK. Les tailles essayées sont 0, 10 et
65538 octets. Le test n'utilise ni vraie socket ni données personnelles.

Pour suivre le code, commencer par
`signedOfferToM4ChunksToM7PublicationAndAuthenticatedAck`, puis par
`damagedChunkCannotBePublishedOrAcknowledgedByTheReceiveFlow` pour le cas d'échec.
Ce parcours teste des primitives de plusieurs membres sans modifier leurs modules.

### Revue de l'intégration réseau M7

Le 27 décembre 2026, les tests existants `IncomingConnectionHandlerTest` et
`OutgoingFileSenderTest` ont été exécutés sur le commit
[`667121e`](https://github.com/Encrypted-LAN-File-Transfer/encrypted-lan-file-transfer/commit/667121e3aedf6fcbee2e22cbe1b0dd998ee176d4)
de #65, dans une copie isolée : **48 tests réussis, aucun échec, erreur ou test ignoré**.
Ils utilisent de vraies connexions locales avec les classes M3/M4 et les
adaptateurs M7 de #64/#65. Sur ce snapshot, le codec de payload était provisoire :
ce résultat seul ne validait pas le codec M2 ni le wiring de l'application JavaFX.

### Contrôle commun avec le vrai codec M2

Le banc [check_m2_m3_m7.py](../../tools/integration/check_m2_m3_m7.py) assemble les
snapshots Git **committés**, dans un dossier temporaire. Il ne change ni la branche
courante ni les sources des autres membres dans le dépôt. Prérequis : Python 3,
Git, JDK 21 et Maven disponibles dans le terminal.

```powershell
git fetch origin
python tools/integration/check_m2_m3_m7.py
```

Le banc s'arrête si les branches sont en conflit. Pour vérifier uniquement le code
en laissant les conflits sous `docs/` explicitement non résolus :

```powershell
python tools/integration/check_m2_m3_m7.py --allow-doc-conflicts
```

La référence M7 par défaut est désormais `origin/develop`, qui contient
`TransferRuntime` et les tests d'historique fusionnés. Le nouveau test
`IdentityRuntimeIntegrationTest` y vérifie le parcours avec deux identités
créées puis rechargées depuis leur PKCS12, deux clés `.pub` exportées/importées,
les contacts SQLite, le transfert sur sockets locales et les deux historiques.
Il simule la comparaison fiable des empreintes ; il ne valide ni l'interface
JavaFX ni une comparaison d'identité réellement effectuée par un utilisateur.
Les anciennes références restent sélectionnables, mais doivent contenir les
classes nécessaires aux tests M3 choisis.

Pour les anciennes suites, il remplace le codec provisoire par `TransferPayloadCodec`
dans les **copies** des tests réseau M7. Si elles utilisent déjà le vrai codec,
elles restent inchangées ; ce mode est enregistré comme `already-production`.
Les helpers de messages bruts restent disponibles. Le banc applique les changements
Java M3 seulement si cela n'écrase aucune modification différente de M2/M7.
Le `pom.xml` M3 est également appliqué pour fournir la dépendance de création
X.509 ; une modification divergente du POM M2/M7 bloque ce passage pour revue.
Les documents et les changements d'autres modules présents dans la branche M3
ne sont pas superposés : ces modules proviennent des snapshots M2/M7. Les fichiers
ignorés sont listés dans le rapport. Les références peuvent être fixées avec `--m2-ref`,
`--m3-ref` et `--m7-ref` ; les changements locaux non committés ne sont pas testés.

Résultat du 27 décembre 2026 : **96 tests, aucun échec, erreur ou test ignoré**,
dont 50 cas réseau M7 avec le vrai codec M2, pour ces snapshots :

| Module | Commit vérifié |
| --- | --- |
| M2 | `74110fa733271909b661d65c53b1ec4d6ff165cf` |
| M3 | `900bd0be6eff241050f1c3e4c62702512ef39efb` |
| M7 | `4d5d73f41b8a9dcafe073cd23b8dcb2d4e077664` |

Le rapport du dernier test terminé se trouve dans
`target/integration/m2-m3-m7-review.json` : commits, adaptations temporaires,
résultats et conflits restants. Pour ce passage, `merge_ready` vaut **true** :
les branches n'ont plus de conflit et les tests sélectionnés passent. Les deux
suites M7 utilisent déjà le vrai codec, sans adaptation temporaire. Le conflit
`docs/protocol.md` signalé lors du premier passage a été résolu par M2 dans
`74110fa`. Ce champ ne remplace pas les revues, la CI ou les validations de l'équipe.
Ce banc ne valide pas le wiring JavaFX, la
persistance réelle des contacts/historiques ni un transfert entre deux ordinateurs.

Après intégration de `develop` à `f3527b2` dans la branche M3, `mvn -B clean verify`
réussit également : **575 tests, aucun échec ni erreur, 2 tests de liens symboliques
ignorés sous Windows**. Cette vérification inclut les tests M2, la réception M7
et l'envoi M7 ainsi que les tests de persistance SQLite. Elle ne remplace pas
l'essai de l'application JavaFX entre deux ordinateurs.

## 5. Revue M3 et points restant à coordonner

La [procédure sur deux ordinateurs](../testing/m3-two-computer-check.md) décrit
le parcours d'acceptation et les preuves à relever après les corrections UI de
#72. Elle est préparée, pas déclarée réussie : les vérifications automatisées
actuelles utilisent des sockets locales sur une seule machine.

- Les opérations RSA, `Cipher`, `Signature` et `KeyStore` créent leurs objets
  localement. Les états mutables du rejeu et de l'ACK sont synchronisés ; cela
  ne dispense pas M7 de gérer la concurrence et la durée de vie des transferts.
- [CryptoArchitectureTest](../../src/test/java/com/encryptedlan/crypto/CryptoArchitectureTest.java)
  vérifie automatiquement les imports des sources de production M3 et refuse
  les modules réseau, transfert, contacts, UI, persistance et JavaFX. Il utilise
  le parseur du JDK, sans nouvelle dépendance Maven : les exemples dans les
  commentaires ou chaînes ne sont pas pris pour des imports. Ce contrôle porte
  sur les déclarations d'import M3, pas sur toutes les références qualifiées ni
  sur le graphe complet du projet ; le garde-fou global reste à coordonner avec M5.
- L'inspection des classes de production M3 et des helpers de protocole n'a
  trouvé aucun affichage de clés, de passphrases ou de contenu clair.
- **Point M4 à corriger** : `SessionKeyTest.testDifferentKeys` affiche encore
  deux clés AES de test avec `System.out.println`. Retirer ces deux affichages
  avec leur propriétaire ; ils ne sont pas nécessaires aux assertions. Les
  classes M4 n'ont pas été modifiées pendant cet audit.
- **M2/M4/M7, #59/#63** : formats Crypto et cycle de vie v1 approuvés. Les codecs M2
  et la réception partielle sont fusionnés via #66 ; le conflit documentaire est
  résolu et le contrôle combiné passe. L'envoi #65 est fusionné ; restent le wiring
  de l'application et les quotas. La v1 accepte un cache anti-rejeu non
  persistant et n'ajoute pas de hash du fichier complet.
- **M5/M6** : raccorder `createIdentity(path, passphrase)` au premier lancement,
  le chemin configuré et l'écran de passphrase. La création du certificat local
  est désormais fournie par M3 ; `saveIdentity` reste disponible pour un certificat
  fourni séparément. Aucun mot de passe ne doit figurer dans les logs.
- **M7** : la réception #64 et l'envoi #65 sont fusionnés et le contrôle avec le
  vrai codec M2 passe. Le wiring et un essai avec deux
  instances de l'application restent à terminer avec les propriétaires.

Ne pas journaliser de clés, passphrases ou données de fichier. Les valeurs de
temps et de capacité utilisées dans les tests sont des fixtures, pas des valeurs
de production déjà approuvées. Le certificat stocké localement ne vaut pas
approbation automatique de l'identité d'un contact.
