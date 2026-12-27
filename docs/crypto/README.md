# Crypto M3 : état des livrables et guide d'intégration

État au 26 décembre 2026. Ce README décrit le code disponible, pas un transfert
réseau complet déjà opérationnel. Les formats encore proposés sont détaillés
dans le [contrat M3/M4/M2/M7](../integration/m3-crypto-contract-proposal.md).

## 1. Les classes et leur utilité

Les fichiers Crypto sont dans `src/main/java/com/encryptedlan/crypto`.
Le header et son authentification sont dans `com.encryptedlan.transfer.protocol` :
cette couche peut utiliser Crypto et les règles de transfert, sans créer de
dépendance inverse de Crypto vers le réseau ou le transfert.

| Classe | Pourquoi elle existe | État |
| --- | --- | --- |
| `CryptoException` | Signaler un échec cryptographique et conserver sa cause technique | Implémentée et testée |
| `KeyPairManager` | Générer RSA-3072, importer/exporter la clé publique et sauvegarder/recharger une identité PKCS12 protégée | Implémenté et testé ; certificat à fournir |
| `Fingerprint` | Identifier une clé publique par son SHA-256 et l'afficher en majuscules par groupes de quatre | Implémenté et testé |
| `Identity` | Réunir les clés publique/privée RSA-3072 correspondantes et leur empreinte | Implémentée et testée |
| `SignatureUtil` | Signer des octets avec la clé privée et vérifier avec la clé publique | Implémenté et testé |
| `TransferHeader` | Conserver les métadonnées immuables et exposer `toSignedBytes()` | Implémenté et testé ; format proposé |
| `TransferHeaderCodec` | Encoder/décoder exactement ces métadonnées, avec des limites strictes | Implémenté et testé ; format proposé |
| `RsaOaepKeyWrapper` | Protéger la clé AES pour le destinataire et la récupérer avec sa clé privée | Implémenté et testé ; profil partagé à approuver |
| `TransferReplayGuard` | Refuser les timestamps hors fenêtre et les UUID déjà acceptés | Implémenté et testé ; politique de redémarrage ouverte |
| `TransferHeaderAuthenticator` | Vérifier l'expéditeur attendu, le destinataire, la signature et le rejeu | Référence locale testée ; raccordement M7 à faire |
| `FinalAckAuthenticator` | Authentifier la confirmation finale et reconnaître ses doublons | Référence locale testée ; contrat à approuver |

« Implémenté et testé » ne signifie pas encore « relu, approuvé et fusionné ».
La définition de fin du plan d'équipe demande également ces validations.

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
   proposé. Modifier le tableau retourné ne modifie pas le header.
5. **Clé de session** : une nouvelle clé AES-256 pour chaque transfert ; RSA-OAEP
   l'enveloppe pour le destinataire. M4 utilise ensuite AES-GCM pour les chunks.
6. **Publication puis ACK** : M7 publie seulement les données authentifiées et
   complètes. L'émetteur attend ensuite un ACK authentifié avant son état COMPLETED.

## 3. Parcours d'intégration pour M7

La façade de chunks reste celle de Norhane : `CryptoService` / `CryptoServiceImpl`.
Les helpers M3 ne créent ni deuxième gestionnaire de sessions ni lecteur réseau.

### Avant la réception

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
   les paramètres OAEP explicitement approuvés. Le candidat utilise SHA-256,
   MGF1-SHA256 et un label vide ; il n'est pas encore figé par l'équipe.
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
3. Réutiliser ses octets mis en cache pour les retransmissions. Ne pas recréer
   un objet d'ACK et ne pas republier le fichier à chaque doublon.
4. L'émetteur utilise `FinalAckAuthenticator.forSender(header, aesKey)` :
   `verify(payload)` retourne `true` une seule fois, puis `false` pour un doublon
   identique déjà authentifié. Un ACK invalide lève `CryptoException`.
5. Fermer les objets d'ACK et retirer les contextes selon la politique de
   rétention approuvée. Un listener terminal générique ne doit pas supprimer
   la clé avant la création de l'ACK. Un ACK perdu ne supprime pas le fichier publié.

La classe d'ACK ne peut pas prouver elle-même la publication sur disque : cet
ordre d'appels est une responsabilité explicite de M7.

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

## 5. Revue M3 et points restant à coordonner

- Les opérations RSA, `Cipher`, `Signature` et `KeyStore` créent leurs objets
  localement. Les états mutables du rejeu et de l'ACK sont synchronisés ; cela
  ne dispense pas M7 de gérer la concurrence et la durée de vie des transferts.
- L'inspection des imports de production Crypto n'a trouvé aucune dépendance
  vers réseau, transfert, UI, contacts ou persistance. Le garde-fou automatique
  global d'architecture prévu dans le plan reste à coordonner avec M5.
- L'inspection des classes de production M3 et des helpers de protocole n'a
  trouvé aucun affichage de clés, de passphrases ou de contenu clair.
- **Point M4 à corriger** : `SessionKeyTest.testDifferentKeys` affiche encore
  deux clés AES de test avec `System.out.println`. Retirer ces deux affichages
  avec leur propriétaire ; ils ne sont pas nécessaires aux assertions. Les
  classes M4 n'ont pas été modifiées pendant cet audit.
- **M2/M4/M7, #59** : valider les formats et paramètres proposés, l'authentification
  des autres contrôles, la liaison à la connexion, les délais/retransmissions,
  les quotas, le rejeu après redémarrage et l'éventuel hash du fichier complet.
- **M5/M6** : fournir la création initiale du certificat/PKCS12, les chemins et
  l'écran de passphrase. `saveIdentity` exige un certificat X.509 correspondant
  et ne le fabrique pas. Aucun mot de passe ne doit figurer dans les logs.
- **M7** : raccorder les helpers au vrai service et au réseau, puis tester le
  parcours entre deux instances. Les tests en mémoire ne remplacent pas cet essai.

Ne pas journaliser de clés, passphrases ou données de fichier. Les valeurs de
temps et de capacité utilisées dans les tests sont des fixtures, pas des valeurs
de production déjà approuvées. Le certificat stocké localement ne vaut pas
approbation automatique de l'identité d'un contact.
