# Identité locale : contrat de démarrage M3 / M5 / M6

La demande de M7 dans [#57](https://github.com/Encrypted-LAN-File-Transfer/encrypted-lan-file-transfer/issues/57#issuecomment-8124482305)
est couverte par cette méthode publique :

```java
public Identity createIdentity(Path destination, char[] passphrase) throws CryptoException
```

Elle appartient à `com.encryptedlan.crypto.KeyPairManager`. Un seul appel génère
RSA-3072, crée le certificat X.509 auto-signé nécessaire au PKCS12, enregistre
l'identité puis la retourne. Si l'enregistrement échoue, aucune identité n'est
retournée comme si la configuration avait réussi.

## Appels à raccorder dans l'application

| Situation | Action |
| --- | --- |
| Premier lancement explicitement confirmé | `manager.createIdentity(path, passphrase)` |
| Identité déjà configurée | `manager.loadIdentity(path, passphrase)` |
| Passphrase incorrecte ou fichier illisible/endommagé | Afficher l'échec ; proposer de réessayer ou sélectionner l'identité existante |
| Fichier déjà présent pendant la création | Échec ; aucun remplacement ni récupération automatique |

Ne jamais mettre `createIdentity` dans le `catch` d'un échec de `loadIdentity`.
Une nouvelle identité change l'empreinte : ce serait un changement d'identité,
pas une réparation. La récupération d'une identité perdue exige une action
explicite de l'utilisateur et une nouvelle vérification par ses contacts.

M5 fournit le chemin configuré. Son dossier parent doit exister et être contrôlé
par l'utilisateur. Le helper M3 ne choisit pas de chemin par défaut et ne crée pas
de dossier. À la création du fichier, il réutilise `saveIdentity` : POSIX `0600`
ou ACL Windows limitée au compte courant, sans repli sur des permissions larges.
`CREATE_NEW` assure le refus de remplacement, même si deux créations se croisent.
Un arrêt brutal peut encore laisser un fichier incomplet : ne pas le remplacer
automatiquement au démarrage suivant.

M6 recueille une passphrase non vide dans un `char[]`, lance la création ou le
chargement dans une tâche de fond et transmet l'`Identity` obtenue au runtime M7.
La génération RSA, le PKCS12 et les accès disque sont bloquants : ne pas les
exécuter sur le thread JavaFX. L'appelant efface son tableau dans un `finally` :

```java
KeyPairManager manager = new KeyPairManager();
try {
    // Seulement dans le parcours de création confirmé, sur un thread de fond.
    Identity identity = manager.createIdentity(identityPath, passphrase);
    // Transmettre identity à TransferRuntime.start(...).
} finally {
    java.util.Arrays.fill(passphrase, '\0');
}
```

Les méthodes M3 effacent leurs copies temporaires de la passphrase et conservent
le tableau de l'appelant inchangé. Elles ne journalisent ni clé ni passphrase.
Ne pas afficher la cause technique complète dans l'interface ni ajouter la
passphrase aux arguments d'un processus. La récupération de la passphrase par
l'UI et son cycle de vie restent à intégrer par M6.

## Certificat local et dépendance

`bcpkix-jdk18on` **1.87** fournit les API publiques de construction X.509 ; Maven
résout aussi ses dépendances Bouncy Castle. Aucun `sun.security.*`, processus
`keytool` ou enregistrement global d'un fournisseur JCA n'est utilisé en production.
La signature du certificat est effectuée via JCA avec `SHA256withRSA`.

Profil local documenté : X.509 v3, sujet et émetteur fixes
`CN=Encrypted LAN File Transfer`, numéro de série aléatoire positif d'au plus
160 bits, `BasicConstraints(false)` et usages `digitalSignature` / `keyEncipherment`.
La validité va de cinq minutes avant la création à 3650 jours après celle-ci.
Ce choix concerne le conteneur local ; il ne change pas le timestamp des offres,
la fenêtre anti-rejeu ou les formats réseau approuvés. Le chargement existant
ne traite pas ce certificat comme une validation PKIX de pair et n'introduit
pas de nouvelle politique d'expiration des identités.

Le certificat n'est pas une preuve d'identité délivrée par une autorité. L'échange
de contacts reste celui des clés publiques SPKI et de leurs empreintes SHA-256,
à vérifier par un canal fiable. Ne pas importer un certificat entier à la place
du fichier `.pub` attendu et ne jamais partager le fichier `.p12` avec un contact.

## Vérification

```powershell
mvn -B "-Dtest=IdentityCreationTest,IdentityStorageTest,KeyPairManagerTest,CryptoArchitectureTest" test
```

Les trois nouveaux tests couvrent le certificat et la clé rechargés avec le JDK,
l'absence de remplacement d'une identité ou d'un fichier endommagé, et les erreurs
d'arguments ou de stockage. Les tests de stockage existants contrôlent notamment
les permissions privées et le refus des modèles de permissions non supportés.
Le branchement JavaFX et le lancement complet de l'application restent à vérifier
avec M5/M6/M7.
