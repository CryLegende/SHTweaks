<div align="center">

<img src="assets/logo.png" alt="SkyHand" width="140">

# SHTweaks

*Petits réglages de gameplay d'Opale, un module par réglage, et le module essentials pour les fonctions toutes petites.*

<img src="https://img.shields.io/badge/Paper-26.4-f2a900?style=for-the-badge" alt="Paper 26.4"> <img src="https://img.shields.io/badge/Java-25-e76f00?style=for-the-badge" alt="Java 25"> <img src="https://img.shields.io/badge/SkyHand-Opale-3aa655?style=for-the-badge" alt="SkyHand Opale">

</div>

---

## Présentation

Chaque réglage est un module, avec son fichier `modules/<module>.yml` : son en-tête dit ce qu'il fait, ses commandes et ses permissions, `enabled` l'active ou le coupe. `/shtweaks reload` relit tous les fichiers, `/shtweaks reload <module>` un seul ; un fichier illisible laisse son module tourner avec ses réglages d'avant et la commande nomme le fichier et la ligne fautive. Une option apportée par une nouvelle version s'ajoute seule au fichier du module, avec son commentaire.

Utilisé sur : **Opale · Lobby**.

## Modules

| Module | Effet |
|---|---|
| `doors` | Portes, trappes et portillons qui reprennent leur état ; doubles portes et trappes voisines ouvertes ensemble |
| `redstonelimit` | Freine la redstone trop rapide (horloges, machines à lag) : pendant une période (`period-ticks`, 3 s), un bloc qui s'est déjà allumé plus de `per-block` fois (2 ; 3 pour les observateurs, `per-block-types`) est refusé, et un chunk qui a déjà laissé passer plus de `per-chunk` allumages (1 024) refuse tous les suivants ; un piston qui pousserait plus de `max-piston-push` blocs ne bouge pas. Un bloc refusé fume une fois par période et les joueurs proches sont prévenus au plus une fois toutes les 5 minutes. Au début de la période suivante, les blocs refusés repartent (`replay`, même relance que le module `redstone`) : un répéteur alimenté se rallume au lieu de rester éteint, une horloge reprend, plus lentement au lieu de s'arrêter. Si le chunk se décharge avant, ses blocs sont gardés dans ses données et relancés quand il tourne de nouveau (sur une île sans membre connecté, SuperiorSkyblock2 refuse la relance et le module `redstone` la reprend). Au plus `replay-max-per-period` relances (1 000) par période, les autres attendent la suivante. Les joueurs proches lisent `redstonelimit.slowed`, ou `slowed-chunk` quand tout le chunk est saturé. Pour un membre de l'île (et le staff), cet avertissement se clique (`show`) : les blocs freinés autour de lui, dans un rayon de `show.radius` (64), sont entourés en rouge pendant `show.seconds` (15), même derrière un mur, et un message donne le nombre des autres et la place du plus proche. Les contours sont des displays envoyés par PacketEvents au seul joueur qui a cliqué : aucune entité sur le serveur, rien n'est fait tant que personne ne clique. Les allumages arrivent de plusieurs fils à la fois (mondes et régions) : compteurs concurrents, une instance neuve par période, relance entre deux ticks sur le thread principal. `/shtweaks redstonelimit stats` donne les allumages comptés, refusés, relancés et le coût mesuré |
| `redstone` | Relance la redstone que SuperiorSkyblock2 a bloquée sur une île sans membre connecté (`disable-redstone-offline`) : sans lui, répéteurs, comparateurs, torches et horloges restent figés au retour du joueur |
| `lavawarn` | Prévient les joueurs proches quand de la lave se transforme en obsidienne (message et son, dans un rayon) |
| `ambientsounds` | Sons d'ambiance joués à intervalles réguliers ou aléatoires à une position d'un monde, aux seuls joueurs à portée. Une boucle ou une musique (`loop`) est propre à chaque joueur : elle commence quand il arrive à portée et reprend une fois finie. Chaque son suit un curseur des options de son du joueur (`category`), et un joueur peut tout couper (option du menu `/settings`) : son choix est gardé sur lui |
| `refill` | Recharge automatique de la main : quand un joueur pose, lance, mange ou utilise le dernier objet du stack qu'il tient (main ou seconde main), le même objet pris dans son inventaire prend sa place. Le stack de remplacement est pris hors de la barre d'action (les autres cases de la barre ne sont jamais vidées) et doit être identique (`isSimilar` : nom, description, enchantements...) ; `stack-choice` choisit le plus gros, le plus petit ou le premier. Seul le jeu qui consomme l'objet déclenche la recharge (clic droit dont l'usage n'est pas refusé, clic sur une entité, aliment mangé) : un objet lâché, rangé ou qu'un plugin retire en refusant le clic ne recharge rien, pas plus que les outils, armes et armures. Mondes (`worlds`) et objets exclus (`excluded`) réglables. Chaque joueur la coupe ou la remet dans le menu `/settings` ; son choix est gardé sur lui, `default-on` vaut pour ceux qui n'ont rien choisi. Sa première recharge lui envoie une phrase qui explique la recharge et où la couper (`refill.tip`), chaque recharge joue un son (`sound`, réglable). Avec SHInventoryPages 2.5.0 ou plus (`pages: true`), quand la page portée n'a plus l'objet, une pile est prise dans les autres pages du joueur (pages réservées sautées) et la barre d'action dit laquelle (`refill.from-page`). À chaque recharge, la barre d'action dit aussi combien il reste de l'objet, pile en main, inventaire et autres pages comprises (`remaining`, `refill.remaining` ; `refill.remaining-low` quand il en reste `low-stacks` pile ou moins) : compté une fois par recharge, jamais à chaque bloc posé, et la ligne attend si un autre plugin vient d'écrire à cet endroit (partage de la barre d'action de DivineMC). Les écouteurs notent seulement la case ; une seule tâche par tick, sur le thread principal, contrôle les cases notées et ne fait rien quand il n'y en a pas |
| `condense` | `/condense allpages` : la commande `/condense` (Essentials) compacte l'inventaire porté puis chacune des autres pages d'inventaire de SHInventoryPages, avec les règles de `/condense` sans argument : un objet devient un bloc quand une recette carrée ou sans forme de 4 ou 9 exemplaires de cet objet seul le donne et que le bloc se redéfait en ces objets (lingots, pépites, diamants, émeraudes, lapis, redstone, charbon, blé, slime...), un bloc obtenu qui se compacte à son tour l'est aussi (pépites, lingots, blocs). Un objet renommé ou modifié par un plugin n'est jamais compacté. Chaque page est compactée chez elle : ses blocs et le reste restent dans la même page, et un compactage dont les blocs ne tiennent pas est réduit. Dans l'inventaire porté, la main secondaire compte, l'armure jamais. SHInventoryPages garde une copie de toutes les pages dans son historique juste avant. Un seul message résume le tout. Le module se place devant l'exécuteur de la commande (`command`, ses alias suivent) et lui laisse tout le reste ; `argument`, `permission` (celle de la commande, demandée en plus de `shtweaks.condense.allpages`) et `cooldown-ticks` réglables. Les recettes du serveur sont lues en un seul passage au premier compactage |
| `kittycannon` | `/kittycannon` lance un chat qui explose |
| `void` | Un joueur qui tombe sous la hauteur `below` (-50) est ramené au point de retour du monde où il se trouve (`worlds`), sans dégâts de chute, avec le son « téléportation » de la charte ; un monde peut avoir sa propre hauteur, un joueur en spectateur n'est jamais ramené. Avec `kill-in-combat: true` (éteint par défaut), un joueur en combat (`SHCombat`) n'est pas ramené : il meurt à cette hauteur, qui doit rester dans la région WorldGuard où l'on se bat, et son dernier adversaire est le tueur. `/shtweaks void set`, lancé en jeu, fait de sa position le point de retour du monde et l'écrit dans `modules/void.yml` sans toucher au reste du fichier |
| `mobmoney` | Un joueur qui tue un mob reçoit quelques SHCoins, directement sur son compte (économie d'Essentials), avec un texte flottant que lui seul voit (messages.yml `mobmoney.text`), un son et une particule pour lui seul. La table `mobs` donne par type de mob un montant tiré entre `min` et `max` et une `chance` en pourcent ; un mob absent ne rapporte rien. Il faut un joueur pour tueur. Réglables : mondes coupés (`disabled-worlds`), origines coupées (`excluded-spawn-reasons`, `SLIME_SPLIT` par défaut), bébés, créatif, bonus de Butin par niveau (`looting-percent`), son, particule, texte flottant (distance, hauteur, durée, regroupement). Le texte est envoyé par paquets (PacketEvents) : le serveur ne tient aucune entité ; sans PacketEvents, le gain arrive sans texte. SHMoney le range dans sa source « mobs » (`regles-par-classe` de son `sources.yml`, classe `org.Cry_Legende.sHTweaks.modules.MobMoney`). La permission `shtweaks.mobmoney.earn` (vraie par défaut) peut être retirée à un joueur |
| `elevage` | Trop d'animaux ou de villageois au même endroit : toutes les 30 s (`cycle-ticks`), les animaux proches sont regroupés (un animal fait partie du groupe dès qu'un membre est à moins de `distance` blocs, en chaîne) et chaque profil agit selon la taille du groupe : `remove-random-movement` (plus de déplacements au hasard), `disable-collisions`, `disable-breeding` (reproduction bloquée, message `elevage.breeding-disabled`), `kill` (le surplus est tué, les plus jeunes d'abord). Cinq profils livrés : `soft-nerf` (15 animaux à 5 blocs), `soft-limit` (20 de la même espèce à 5 blocs), `villageois` (10 à 40 blocs), `trim` (31 de la même espèce à 5 blocs), `trim-sparse` (110 à 160 blocs). Jamais touchés : apprivoisés, nommés, en amour, en laisse, montés (ils comptent dans le groupe), types et métadonnées listés (`exclusions`). La liste des animaux est prise une fois par cycle puis lue en `spread-ticks` (20) morceaux, un par tick, pour ne pas faire de pic ; le regroupement se fait hors des fils de jeu et chaque action est rejouée sur le fil de l'animal ; un groupe qui se défait rend à ses animaux ce qui leur a été retiré. `/shtweaks elevage stats` donne le coût du dernier cycle et la moyenne |
| `invitations` | Dit aux menus quelles invitations d'île sont encore valables, avec trois variables (plus bas) : SuperiorSkyblock2 les oublie au bout de 5 minutes et n'en donne aucune. Ni tâche ni écouteur |
| `visites` | Un joueur se téléporte sur une île qui n'attend pas de visite (ni panneau d'accueil, ni warp ouvert) : ses membres connectés le lisent, avec deux boutons, le faire partir ou fermer l'île |
| `islandrank` | Annonce au joueur, dans le chat, les mouvements utiles de son île au classement, celui du scoreboard (`%superior_island_top_level_position%`, tri par niveau de SuperiorSkyblock2). Chaque joueur connecté est vérifié toutes les 5 minutes (`interval-seconds`, compté depuis sa connexion) et sa place comparée à la dernière qui lui a été annoncée ; la première vérification note la place sans message. Un message part au plus une fois par heure par joueur (`cooldown-minutes`) quand l'île a gagné au moins 25 % de sa place annoncée et au moins 5 places (`climb`), entre dans un palier (`tiers` : top 1 000, 500, 100, 50, 20, 10, 3, 1er), gagne une place dans le top 20 (`every-place-top`), ou, seul cas de baisse, a été dépassée alors qu'elle était dans le top 10 (`overtaken-top`) : le message nomme l'île juste devant et les niveaux qui manquent pour repasser devant. Une île qui recule beaucoup ailleurs repart de sa nouvelle place sans message. Une ligne par annonce, cliquable vers `/is top` (`click-command`, survol `islandrank.hover`), son « info » de la charte pour une montée (`sound`), rien pour une baisse. Chaque membre de l'île est suivi pour lui-même ; place et heure de l'annonce sont gardées sur le joueur (redémarrages compris), un joueur qui change d'île repart de zéro. Une tâche par seconde sur le thread principal vérifie les joueurs dont l'heure est venue |
| `cropsloots` | Récolte de l'île : une culture mûre récoltée par un joueur (sans Toucher de soie ; pastèque ou citrouille tenant à sa tige) a une chance de faire apparaître une orbe d'expérience (`chance-exp`, `exp`) et une chance de donner un loot (`chance-item`), tiré selon les poids `drops` de la culture parmi les objets rangés dans `cropsloots/loots.yml` (à poids égaux sans `drops`). Cactus, canne à sucre et kelp ne peuvent pas être réglés (rien n'y distingue un bloc mûr) : une entrée à leur nom est ignorée avec un avertissement. Le loot tombe au sol avec le message `cropsloots.loot-found`. Les cultures sont lues une fois au démarrage du module : un bloc cassé qui n'est pas une culture coûte une recherche dans une table. Journal SHLogs (dossier `logs.folder`) : un résumé par joueur toutes les 10 minutes dans `recoltes`, une ligne par loot dans `loots`. Les objets se gèrent en jeu : `/shtweaks cropsloots add|remove|list|give` (ou `/shcropsloots ...`) |
| `trouvailles` | Un minerai sorti d'un générateur (à lave et eau, ou bloc générateur d'EliteGenerator) et cassé par un joueur, ou un loot de récolte, lui répond : quelques notes, des particules de sa couleur, son nom au-dessus du viseur et un léger coup de caméra, d'autant plus fort que sa chance dans ce générateur est faible (`seuils`). Il ne donne rien et ne change aucune chance ; chaque joueur l'éteint dans `/settings` |
| `raccourcis` | Deux raccourcis du joueur. La touche F (échange des mains) lance les commandes de la première action dont la permission, le monde, la région WorldGuard et les conditions (`si`, placeholders) conviennent, et annule l'échange ; `attente-ticks` laisse le double appui à un autre plugin ; trois modes au choix de chaque joueur (menu rapide, téléportation, rien = touche normale). Le shift + clic droit sur un autre joueur lance des commandes réglées, dans les mondes autorisés et hors des régions interdites |
| `jumppads` | Plaques de saut : une plaque de pression ou un bloc de slime lance le joueur qui marche dessus (puissance, angle, direction, permission et particule par plaque), `/shtweaks jumppads create`, `delete`, `set`, `info`, `list` |
| `autotool` | Change d'outil pour le plus adapté de la barre d'action quand le joueur clique sur un bloc ou frappe une entité ; `/autotool` le coupe pour soi |
| `customcrafting` | Recettes vanilla retirées, crafts bloqués (le résultat affiche un objet explicatif), recettes SkyHand et livre de recettes. Le serveur renvoie tout aux joueurs en ligne à chaque changement de recettes : un fichier relu sans changement n'en fait aucun, les autres partent groupés. Module coupé : ses recettes partent, les recettes vanilla reviennent |
| `islandqueue` | File d'attente de création d'îles SuperiorSkyblock2 : une création par créneau, les autres joueurs attendent leur tour. `schematic` : modèle d'île utilisé (s'il n'existe pas, la console donne la liste des modèles et le premier est pris) |
| `snow` | Flocons de neige autour des joueurs des mondes choisis, à ciel ouvert seulement ; `/snow` la coupe pour soi. La hauteur des toits est gardée en mémoire (`roof.cache-seconds`, 10 minutes) ; `/shtweaks reload snow` l'oublie |
| `appletree` | Drops en plus (pomme, pomme dorée, fèves de cacao...) quand des feuilles naturelles disparaissent ou sont cassées. Code de Topicfly (SHAppleTree), repris avec son paquet `fr.topicfly.SHAppleTree` |
| `essentials` | Les petites fonctions de base, une section chacune dans `modules/essentials.yml` (zones, blocs temporaires, écran de chargement, garde-fous, objets d'avant 1.20.5, objets au sol, enclumes, cultures, animaux, pancartes... voir plus bas) |

Permissions au format `shtweaks.<module>.<permission>` : `shtweaks.signedit.use`, `shtweaks.signedit.bypass`, `shtweaks.doors.bypass`, `shtweaks.playerinteract.use`, `shtweaks.jumppads.use`, `shtweaks.jumppads.bypass.maxpower`, `shtweaks.snow.toggle`, `shtweaks.kittycannon.use`, `shtweaks.invisibleframes.use`, `shtweaks.condense.allpages`.

## Module essentials : les petites fonctions de base

Les fonctions ultra basiques, avec très peu d'options, qui ne méritent ni un plugin ni un module entier : chacune est une classe à part avec sa section et son `enabled` dans `modules/essentials.yml` (une fonction coupée ne charge ni n'écoute rien ; une fonction dont un plugin manque reste coupée, `/shtweaks essentials functions` dit pourquoi). `/shtweaks reload essentials` relit le fichier, comme `/shtweaks reload` suivi du nom d'une fonction (`/shtweaks reload eggs`).

| Fonction | Effet |
|---|---|
| `zones` | Par région WorldGuard : vitesse de marche, effets donnés tant qu'on y est (rendus en sortant), commande à l'entrée, objets et expérience gardés à la mort. Entrée et sortie vues par le gestionnaire de session de WorldGuard (≈ 1,6 µs par bloc franchi), rien par paquet |
| `tempblocks` | Un bloc posé dans une région WorldGuard de `regions` (`monde:région`) n'est pas consommé et disparaît après `delay` secondes, sans drop, avec un hologramme de compte à rebours ; ce qu'il y avait à sa place revient (herbe, neige, dalle du décor...) ; `blacklist` : blocs qu'on ne peut pas poser ; `falling-blocks` (`false`) : ceux qui tombent (sable, gravier, enclume...) non plus, ils resteraient là où ils atterrissent. Les blocs encore là à l'arrêt sont retirés tout de suite, ceux d'un arrêt brutal au démarrage suivant (`tempblocks.yml`). Chaque bloc a sa tâche sur le fil de sa région |
| `loadingscreen` | Plus d'écran « Chargement du terrain » au changement de monde (client 1.21.5 et plus, mondes de même dimension, ni véhicule, ni mort, ni Bedrock) : gravité du client coupée à l'arrivée puis rendue quand ses chunks sont arrivés, serveur prévenu que le client est prêt, entités de l'ancien monde oubliées du client, même ciel annoncé pour tous les mondes dès la connexion (un monde plat ne demande plus d'écran). Demande packetevents. `/shtweaks essentials loadingscreen` : compteurs |
| `gardefous` | Crafter, golem de cuivre, ghast heureux, bundle (remplissage), cube de soufre, potions 1.21 listées, lances (plafond des dégâts contre un joueur, lances retirées du butin des mobs), barre de localisation et marchand ambulant : un interrupteur chacun |
| `legacyitems` | Objets enregistrés avant la 1.20.5 : leurs tags de plugin sont relus (branché une fois au chargement du plugin : couper la fonction ne vaut qu'au démarrage suivant) et remis aux objets déjà relus sans eux (catalogue `reparations.yml`) |
| `items` | Items au sol insensibles à la lave, au feu et aux explosions, sauf ceux exclus |
| `anvils` | Enclumes qui ne s'usent pas dans certains mondes |
| `crops` | S'accroupir fait pousser les cultures listées |
| `sculk` | Second coup demandé avant de casser un catalyseur de sculk sans Toucher de soie |
| `amethyst` | Nombre d'éclats lâchés par une grappe d'améthyste, cassée par un joueur, un piston ou un liquide |
| `farmland` | Terres labourées toujours humides dans les mondes choisis : elles ne sèchent pas et ne redeviennent pas de la terre en séchant ou sous un bloc posé dessus ; le piétinement (saut, chute) est empêché pour les joueurs, les mobs ou personne selon `trample` (`PLAYERS` par défaut). Une terre sèche se mouille dès qu'un bloc voisin change ou qu'une voisine essaie de sécher ; une terre déjà humide qui essaie de sécher ne change pas et rien n'est envoyé aux joueurs |
| `bonemeal` | La poudre d'os n'a aucun effet sur les fleurs à deux blocs de haut (tournesol, lilas, rosier, pivoine), qu'un joueur ou un distributeur l'utilise : en vanilla elle fait tomber une copie de la fleur. La poudre d'os n'est pas consommée ; la liste des blocs est réglable |
| `slimes` | Les slimes et cubes de magma nés d'un spawner ne se divisent pas en mourant (`spawn-reasons`, `types` réglables). Avec WildStacker, chaque slime d'une pile meurt une fois et lâche le butin de `WildStacker/loottables/slime.json`, avec la même chance pour toutes les tailles (un spawner remplit la même pile tant qu'elle vit, sa taille n'est tirée qu'une fois) ; les slimes d'œuf, naturels ou de commande se divisent comme en vanilla |
| `signedit` | Modifier une pancarte déjà écrite : VIP, sur son île |
| `entityplace` | Une entité posée par un joueur (coussin, et toute entité que WorldGuard ne connaît pas) est refusée là où le drapeau `build` de WorldGuard l'interdit, comme un bloc ; sur une île, elle suit aussi le droit « construire » de SuperiorSkyblock2 (visiteurs refusés). `ignored-entities` liste les entités jamais refusées |
| `anvilcost` | Une opération d'enclume (réparer, combiner, renommer) ne coûte jamais plus de `max-cost` niveaux (39) et n'affiche plus « Trop cher ! » : la limite de l'enclume est levée à son ouverture, puis le coût calculé par le jeu est ramené à `max-cost`. Le travail déjà fait gardé sur l'objet, qui double à chaque passage, est lui aussi ramené à `max-cost` : sans ça il finirait par déborder et l'objet redeviendrait « Trop cher ! » |
| `invisibleframes` | Accroupi + clic droit sur un cadre (ou cadre lumineux) qui tient un objet : le cadre devient invisible, l'objet reste ; accroupi + clic droit sur un cadre invisible, ou un coup dessus (main, flèche ou trident du joueur), le rend visible sans faire tomber l'objet. Particules autour du cadre, son « validation » et barre d'action pour le joueur ; ce que les protections refusent (île d'un autre, zone protégée) et les cadres fixés (`Fixed`) des plugins et du staff ne sont pas touchés |
| `spamkick` | Le jeu n'expulse plus un joueur pour spam (`disconnect.spam`) : commandes ou messages tapés trop vite, complétions ou clics du livre de recettes en rafale. Les complétions et les recettes en trop restent ignorées par le serveur. L'expulsion étant la seule limite des commandes, un joueur qui en envoie plus de `commands-per-second` par seconde (20, `command-burst` 40 d'un coup) voit les suivantes ignorées le temps de souffler (`spamkick.too-fast` dans la barre d'action), sans être expulsé ; une rafale de `/sell` à la main ou par macro passe sans souci |
| `spawnersafk` | Un joueur AFK (Essentials) ne fait plus apparaître de monstres : ses spawners s'arrêtent, comme les apparitions naturelles autour de lui. Le module retire le joueur de ceux qui comptent pour les apparitions (`Player#setAffectsSpawning`) quand il passe AFK et le remet à son retour : un spawner garde exactement sa propre portée (16 blocs, 20/24/32 avec les améliorations d'île), sans scan à chaque apparition. Pour WildStacker, il faut le WildStacker de SkyHand, dont les spawners lisent ce même indicateur. Mondes réglables (`worlds`, vide = tous), `/shtweaks spawnersafk status` ; la permission `shtweaks.spawnersafk.bypass` garde un joueur AFK actif |
| `eggs` | Un œuf lancé ne fait pas éclore de poule hors de l'île dont le lanceur est membre (il se tient sur l'île d'un autre ou hors de toute île, ou l'œuf tombe sur l'île voisine : le point d'impact compte) ni dans les mondes de la liste `worlds` (`spawn`, `arene`, `minijeux`). Le lanceur reçoit le message `eggs.blocked` ; la permission `shtweaks.eggs.bypass` lève la règle. Sans SuperiorSkyblock2, seule la liste de mondes compte |
| `pets` | Un joueur ne blesse pas son propre animal apprivoisé (loup, chat, perroquet, cheval...) : ni de la main, ni avec un projectile qu'il a tiré (`projectiles`, vrai par défaut). La flèche qui touche l'animal disparaît, un trident revient comme d'habitude ; les coups des autres joueurs et des mobs ne changent pas. Mondes réglables (`worlds`, vide = tous) |

## Placeholders

| Placeholder | Valeur |
|---|---|
| `%shtweaks_ambientsounds_status%` | `enabled` si le joueur entend les sons d'ambiance, `disabled` s'il les a coupés |
| `%shtweaks_refill_status%` | `enabled` si la recharge automatique est active pour le joueur, `disabled` s'il l'a coupée |
| `%shtweaks_trouvailles_status%` | `enabled` si les trouvailles sont allumées pour le joueur, `disabled` s'il les a éteintes |
| `%shtweaks_islandqueue_position%` | Rang du joueur dans la file de création d'îles, `0` s'il n'attend pas |
| `%shtweaks_invitations_par%` | Les membres des îles qui l'invitent en ce moment, `;Tom;tom;Lea;lea;` |
| `%shtweaks_invitations_attente%` | Les joueurs que son île invite en ce moment, à lire : `Tom, Lea` |
| `%shtweaks_invitations_recues%` | Combien d'îles l'invitent en ce moment |
| `%shtweaks_invitations_envoyees%` | Les joueurs que son île invite en ce moment, `;Tom;tom;Lea;lea;` |
| `%shtweaks_raccourcis_mode%` | `menu`, `teleportation` ou `rien` : le mode de la touche F du joueur |
| `%shtweaks_raccourcis_utilisee%` | `oui` dès que la touche F a ouvert le menu une fois, sinon `non` |
| `%shtweaks_raccourcis_is_enabled%` | `false` quand la touche F est coupée pour le joueur (mode `rien`) |
| `%shtweaks_autotool_status%` | Texte de `placeholders` du module `autotool` selon l'état du joueur (`enabled` ou `disabled`) |

## Dépendances

- Optionnelles : `EliteGenerator` et `SuperiorSkyblock2` (module `trouvailles` : chance d'un minerai dans le générateur qui l'a sorti), `SHLogs` (journal du module `cropsloots`), `SHInventoryPages` (module `refill` : pile prise dans les autres pages, 2.5.0 ou plus ; module `condense`, coupé sans lui), `ViaVersion` (module `raccourcis` : le menu rapide n'est pas proposé aux clients d'avant 1.21.6), `SuperiorSkyblock2` (modules `redstone`, `islandrank` et `islandqueue`, fonction `signedit` d'essentials, coupés sans lui ; module `redstonelimit` : contours réservés au staff sans lui), `WorldGuard` (module `raccourcis` : régions des actions et shift + clic droit ; module `essentials` : entrée et sortie des régions des zones, fonctions `tempblocks` et `entityplace`, sans lui seules les zones `__global__` marchent), `Essentials` (SHTweaks se charge après lui pour garder `/kittycannon` ; le module `condense` complète son `/condense` ; fonction `spawnersafk`), `PacketEvents` (texte flottant du module `mobmoney` ; contours des blocs freinés du module `redstonelimit` ; fonction `loadingscreen`, coupée sans lui), `PlaceholderAPI` (placeholders), `SHCombat` (module `void` : option `kill-in-combat`, avec PlaceholderAPI).

## Commandes

| Commande | Alias | Description | Permission |
|---|---|---|---|
| `/shtweaks reload` | — | Relit `config.yml`, `messages.yml` et le fichier de chaque module, puis relance les modules ; un fichier illisible ne change rien à ce qu'il règle et la commande le nomme, avec la ligne fautive. | `shtweaks.admin.reload` |
| `/shtweaks reload <module>` | — | Relit le seul fichier de ce module (et ses données) et le relance. | `shtweaks.admin.reload` |
| `/shtweaks modules` | — | Liste les modules et leur état. | `shtweaks.admin.modules` |
| `/shtweaks ambientsounds list` | — | Module `ambientsounds` : les sons, les plus proches d'abord, et combien de joueurs les entendent. | `shtweaks.admin.ambientsounds` |
| `/shtweaks ambientsounds <on\|off\|toggle> <joueur>` | — | Module `ambientsounds` : rend ou coupe les sons d'ambiance à un joueur connecté. | `shtweaks.admin.ambientsounds` |
| `/shtweaks refill <on\|off\|toggle> <joueur>` | — | Module `refill` : active ou coupe la recharge automatique d'un joueur connecté (menu `/settings`). | `shtweaks.admin.refill` |
| `/shtweaks refill stats` | — | Module `refill` : recharges faites et coût mesuré (µs par clic suivi, par case contrôlée, par recherche dans les pages) depuis le démarrage du module. | `shtweaks.admin.refill` |
| `/shtweaks islandrank stats` | — | Module `islandrank` : annonces faites (montées, paliers, îles dépassées), celles qui attendaient la fin du délai, et coût mesuré par vérification depuis le démarrage du module. | `shtweaks.admin.islandrank` |
| `/shtweaks redstonelimit show` | — | Module `redstonelimit` : entoure les blocs freinés autour de soi, comme un clic sur l'avertissement. | aucune sur son île, `shtweaks.admin.redstonelimit` ailleurs |
| `/shtweaks redstonelimit stats` | — | Module `redstonelimit` : allumages comptés, refusés et relancés, et coût mesuré (µs par allumage, ms par relance) depuis le démarrage du module. | `shtweaks.admin.redstonelimit` |
| `/shtweaks spawnersafk status` | — | Fonction `spawnersafk` d'essentials : les joueurs AFK qui ne font plus apparaître de monstres. | `shtweaks.admin.spawnersafk` |
| `/shtweaks furnacexp stats` | — | Fonction `furnacexp` d'essentials : XP des fours donnée et retenue depuis le démarrage. | `shtweaks.admin.furnacexp` |
| `/shtweaks elevage stats` | — | Module `elevage` : dernier cycle (animaux vus, temps pris au jeu et hors du jeu), moyenne et totaux. | `shtweaks.admin.elevage` |
| `/shtweaks void set` | — | Module `void` : votre position devient le point de retour du vide du monde où vous êtes (écrit dans `modules/void.yml`). | `shtweaks.admin.void` |
| `/shtweaks cropsloots add <nom>` | `/shcropsloots add <nom>` | Module `cropsloots` : range l'objet tenu en main dans `cropsloots/loots.yml`. | `shtweaks.admin.cropsloots` |
| `/shtweaks cropsloots remove <nom>` | `/shcropsloots remove <nom>` | Module `cropsloots` : retire un loot. | `shtweaks.admin.cropsloots` |
| `/shtweaks cropsloots list` | `/shcropsloots list` | Module `cropsloots` : les loots rangés et le nombre de cultures actives. | `shtweaks.admin.cropsloots` |
| `/shtweaks cropsloots give <nom> [joueur]` | `/shcropsloots give <nom> [joueur]` | Module `cropsloots` : donne un exemplaire d'un loot, à soi ou à un joueur connecté (comme `/give`). | `shtweaks.admin.cropsloots` |
| `/shtweaks cropsloots reload` | `/shcropsloots reload` | Module `cropsloots` : comme `/shtweaks reload cropsloots`. | `shtweaks.admin.cropsloots` |
| `/shtweaks cropsloots stats` | `/shcropsloots stats` | Module `cropsloots` : cultures traitées, loots trouvés et coût mesuré depuis le démarrage du module. | `shtweaks.admin.cropsloots` |
| `/shtweaks trouvailles <on\|off\|toggle> <joueur>` | — | Module `trouvailles` : allume ou éteint les trouvailles d'un joueur connecté (menu `/settings`). | `shtweaks.admin.trouvailles` |
| `/shtweaks trouvailles essai <joueur> <moment> [bloc]` | — | Module `trouvailles` : joue un moment devant un joueur, avec le nom et la couleur de ce minerai. | `shtweaks.admin.trouvailles` |
| `/shtweaks trouvailles stats` | — | Module `trouvailles` : réponses jouées par moment et coût mesuré depuis le démarrage du module. | `shtweaks.admin.trouvailles` |
| `/shtweaks essentials stats` | — | Module `essentials`, fonction `zones` : régions réglées, joueurs touchés, franchissements de région vus et coût mesuré (µs). | `shtweaks.admin.essentials` |
| `/shtweaks essentials loadingscreen` | — | Fonction `loadingscreen` : changements de monde sans écran de chargement depuis le démarrage. | `shtweaks.admin.essentials` |
| `/shtweaks essentials functions` | — | Chaque fonction d'essentials : active, coupée, plugin absent ou erreur au démarrage. | `shtweaks.admin.essentials` |
| `/kittycannon` | — | Module `kittycannon` : lance un chat qui explose. | `shtweaks.kittycannon.use` |
| `/condense allpages` | `/compact allpages` et les autres alias de `/condense` | Module `condense` : compacte l'inventaire porté et toutes les autres pages d'inventaire en blocs. | `essentials.condense` + `shtweaks.condense.allpages` |
| `/shtweaks raccourcis mode <joueur> [menu\|teleportation\|rien\|suivant]` | — | Module `raccourcis` : montre ou change le mode de la touche F d'un joueur connecté. | `shtweaks.admin.raccourcis` |
| `/shtweaks jumppads <create\|delete\|set\|info\|list\|stats>` | — | Module `jumppads` : crée, supprime, règle et liste les plaques de saut. | `shtweaks.admin.jumppads` |
| `/autotool` | `/shautotooltoggle`, `/autotooltoggle`, `/shatt` | Module `autotool` : active ou désactive l'AutoTool pour soi. | — |
| `/shtweaks autotool stats` | — | Module `autotool` : clics et coups examinés et coût mesuré. | `shtweaks.admin.autotool` |
| `/shtweaks customcrafting list` | — | Module `customcrafting` : recettes personnalisées, crafts bloqués, recettes vanilla retirées et problèmes. | `shtweaks.admin.customcrafting` |
| `/shtweaks islandqueue list` | — | Module `islandqueue` : la file d'attente, l'intervalle et le temps avant le prochain créneau. | `shtweaks.admin.islandqueue` |
| `/snow` | `/snow toggle` | Module `snow` : active ou coupe la neige pour soi. | `shtweaks.snow.toggle` |
| `/shtweaks snow stats` | — | Module `snow` : vagues envoyées et coût mesuré. | `shtweaks.admin.snow` |
| `/shtweaks appletree <saveitem\|list\|remove>` | — | Module `appletree` : enregistre l'objet tenu en main comme drop, liste ou retire les drops. | `shtweaks.admin.appletree` |

`shtweaks.admin` donne toutes les sous-commandes de `/shtweaks`.

## Permissions

| Permission | Description | Par défaut |
|---|---|---|
| `shtweaks.admin` | Toutes les sous-commandes de `/shtweaks` (reload, modules, ambientsounds, refill, islandrank, redstonelimit, spawnersafk, furnacexp, elevage, void, cropsloots, trouvailles, essentials, raccourcis, jumppads, autotool, customcrafting, islandqueue, snow, appletree). | `op` |
| `shtweaks.admin.reload` | Relire les fichiers et relancer les modules, tous ou un seul (`/shtweaks reload [module]`). | `op` |
| `shtweaks.admin.modules` | Lister les modules et leur état (`/shtweaks modules`). | `op` |
| `shtweaks.admin.ambientsounds` | Lister les sons d'ambiance, les couper ou les rendre à un joueur (`/shtweaks ambientsounds`). | `op` |
| `shtweaks.admin.refill` | Activer ou couper la recharge automatique de la main d'un joueur (`/shtweaks refill`). | `op` |
| `shtweaks.admin.islandrank` | Voir combien d'annonces de classement sont parties et ce qu'elles coûtent (/shtweaks islandrank stats). | `op` |
| `shtweaks.admin.redstonelimit` | Voir les allumages de redstone comptés, refusés et relancés, et leur coût (`/shtweaks redstonelimit stats`), et les blocs freinés de toutes les îles (`show`). | `op` |
| `shtweaks.admin.spawnersafk` | Voir les joueurs AFK qui ne font plus apparaître de monstres (`/shtweaks spawnersafk status`). | `op` |
| `shtweaks.admin.furnacexp` | Voir l'XP des fours donnée et retenue depuis le démarrage (`/shtweaks furnacexp stats`). | `op` |
| `shtweaks.admin.elevage` | Voir les mesures du module `elevage` (`/shtweaks elevage stats`). | `op` |
| `shtweaks.eggs.bypass` | Un œuf lancé fait éclore une poule partout (module `eggs`). | `false` |
| `shtweaks.mobmoney.earn` | Gagner de l'argent en tuant des mobs (module `mobmoney`) ; la retirer coupe le gain d'un joueur. | `true` |
| `shtweaks.spawnersafk.bypass` | Un joueur AFK qui l'a compte quand même pour les apparitions de monstres (module `spawnersafk`). | `false` |
| `shtweaks.admin.void` | Placer le point de retour du vide du monde où l'on se trouve (`/shtweaks void set`). | `op` |
| `shtweaks.admin.cropsloots` | Gérer les loots de la récolte (`/shtweaks cropsloots`, `/shcropsloots`). | `op` |
| `shtweaks.admin.trouvailles` | Allumer ou éteindre les trouvailles d'un joueur, jouer un moment, lire le coût (`/shtweaks trouvailles`). | `op` |
| `shtweaks.admin.essentials` | Voir les zones du module `essentials` et ce qu'elles coûtent (`/shtweaks essentials stats`). | `op` |
| `shtweaks.signedit.use` | Modifier une pancarte déjà écrite sur son île. | `op` |
| `shtweaks.signedit.bypass` | Modifier toutes les pancartes, partout. | `op` |
| `shtweaks.doors.bypass` | Les portes, trappes et portillons ouverts ne reprennent pas leur état. | `op` |
| `shtweaks.admin.raccourcis` | Changer le mode de la touche F d'un joueur (`/shtweaks raccourcis mode`). | `op` |
| `shtweaks.admin.jumppads` | Gérer les plaques de saut. | `op` |
| `shtweaks.admin.autotool` | Voir les mesures de l'AutoTool. | `op` |
| `shtweaks.admin.customcrafting` | Lister les recettes personnalisées. | `op` |
| `shtweaks.admin.islandqueue` | Voir la file d'attente de création d'îles. | `op` |
| `shtweaks.admin.snow` | Voir les mesures de la neige. | `op` |
| `shtweaks.admin.appletree` | Gérer les drops des feuilles. | `op` |
| `shtweaks.jumppads.use` | Être lancé par une plaque de saut. | tous |
| `shtweaks.jumppads.bypass.maxpower` | Dépasser la puissance maximale d'une plaque. | `op` |
| `shtweaks.snow.toggle` | Utiliser `/snow`. | tous |
| `shtweaks.playerinteract.use` | Shift + clic droit sur un autre joueur pour lancer les commandes du module `raccourcis`. | `op` |
| `shtweaks.kittycannon.use` | Permet d'utiliser la commande `/kittycannon`. | `op` |
| `shtweaks.invisibleframes.use` | Rendre invisible un cadre qui tient un objet (accroupi + clic droit). | `true` |
| `shtweaks.condense.allpages` | `/condense allpages`, avec la permission de `/condense` (module `condense`). | `true` |

## Configuration

Fichiers par défaut, avec des valeurs d'exemple. Cliquez sur un fichier pour l'ouvrir :

<pre>
plugins/SHTweaks/
├── <a href="src/main/resources/config.yml">config.yml</a>       le commun : modules, commandes, permissions, fichiers
├── <a href="src/main/resources/messages.yml">messages.yml</a>     messages du chat, une section par module
├── modules/
│   ├── <a href="src/main/resources/modules/ambientsounds.yml">ambientsounds.yml</a>
│   ├── <a href="src/main/resources/modules/appletree.yml">appletree.yml</a>
│   ├── <a href="src/main/resources/modules/autotool.yml">autotool.yml</a>
│   ├── <a href="src/main/resources/modules/condense.yml">condense.yml</a>
│   ├── <a href="src/main/resources/modules/cropsloots.yml">cropsloots.yml</a>
│   ├── <a href="src/main/resources/modules/customcrafting.yml">customcrafting.yml</a>
│   ├── <a href="src/main/resources/modules/doors.yml">doors.yml</a>
│   ├── <a href="src/main/resources/modules/elevage.yml">elevage.yml</a>
│   ├── <a href="src/main/resources/modules/essentials.yml">essentials.yml</a>   une section par fonction (zones, tempblocks, loadingscreen, gardefous, legacyitems, items, anvils...)
│   ├── <a href="src/main/resources/modules/invitations.yml">invitations.yml</a>
│   ├── <a href="src/main/resources/modules/islandqueue.yml">islandqueue.yml</a>
│   ├── <a href="src/main/resources/modules/islandrank.yml">islandrank.yml</a>
│   ├── <a href="src/main/resources/modules/jumppads.yml">jumppads.yml</a>
│   ├── <a href="src/main/resources/modules/kittycannon.yml">kittycannon.yml</a>
│   ├── <a href="src/main/resources/modules/lavawarn.yml">lavawarn.yml</a>
│   ├── <a href="src/main/resources/modules/mobmoney.yml">mobmoney.yml</a>
│   ├── <a href="src/main/resources/modules/raccourcis.yml">raccourcis.yml</a>
│   ├── <a href="src/main/resources/modules/redstone.yml">redstone.yml</a>
│   ├── <a href="src/main/resources/modules/redstonelimit.yml">redstonelimit.yml</a>
│   ├── <a href="src/main/resources/modules/refill.yml">refill.yml</a>
│   ├── <a href="src/main/resources/modules/snow.yml">snow.yml</a>
│   ├── <a href="src/main/resources/modules/trouvailles.yml">trouvailles.yml</a>
│   ├── <a href="src/main/resources/modules/visites.yml">visites.yml</a>
│   └── <a href="src/main/resources/modules/void.yml">void.yml</a>
├── autotool/disabled_players.txt   joueurs qui ont coupé l'AutoTool (écrit par le plugin)
├── jumppads/pads.yml               plaques de saut (écrit par les commandes)
├── raccourcis/data.yml             joueurs qui ont coupé la touche F (écrit par le plugin)
├── tempblocks.yml   blocs temporaires en attente (fonction tempblocks, écrit par le plugin)
├── furnacexp-versements.yml   XP à verser à la prochaine connexion (fonction furnacexp, une ligne part une fois versée)
├── reparations.yml  catalogue des objets d'avant 1.20.5 à réparer (fonction legacyitems, lu seul)
└── cropsloots/
    └── loots.yml    objets de la récolte (écrit par /shtweaks cropsloots add)
</pre>

## Compilation

Java 25 et Maven :

```bash
mvn clean package
```

Le pom parent et les classes communes viennent de [SHSocle](https://github.com/CryLegende/SHSocle) : `mvn install` dans son dossier avant la première compilation.

Le jar est généré dans `target/`.

---

<div align="center">

<sub>Développé par <b>Cry_Legende</b> pour le serveur <b>SkyHand</b> · Module <code>appletree</code> : code de <b>Topicfly</b> (SHAppleTree) · Tous droits réservés</sub>

</div>
