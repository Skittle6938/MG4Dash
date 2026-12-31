<div align="center">

<img src="docs/brand/logo.svg" width="112" alt="Logo MG4Dash">

# MG4Dash

**Simply your Dash**

[English](README.md) · **Français**

</div>

MG4Dash remplace l'écran d'accueil de la **MG4** par un tableau de bord plein écran conçu pour son écran 1920 × 720 : climatisation, batterie et autonomie, une carte ou l'appli de votre choix, la météo et les médias sur un seul écran, plus des pages Climatisation, Énergie, Véhicule, Son et Téléphone. Chaque carte peut être déplacée ou remplacée, et tout l'affichage suit les feux de la voiture, en mode sombre, clair ou automatique.

Il fonctionne sur tous les firmwares connus d'autoradio de la MG4 (SWI69, SWI131/132/173, SWI68, SWI133, SWI165, SWI181), en français, anglais, allemand, espagnol, italien, néerlandais, turc, tchèque, grec et portugais (Portugal), en km ou en miles. C'est un logiciel libre, fait par un propriétaire de MG4, pas par SAIC / MG.

> [!NOTE]
> Dernière version stable : **1.9.3** ([versions](https://github.com/Skittle6938/MG4Dash/releases)). Cette page décrit la version actuelle de `main` ; ce qui arrive après la 1.9.3 sort d'abord en bêtas, que l'appli propose par défaut ; désactivez *Inclure les versions bêta (MG4Dash et MG4Radio)* dans Réglages › **Système** (avec *Avancé* activé) pour n'avoir que les versions stables ([Mises à jour](#mises-à-jour-sauvegardes-et-applis-compagnons)).

![Écran d'accueil de MG4Dash](docs/screenshots/home.png)

## Sommaire

1. [Avant d'installer](#avant-dinstaller)
2. [Installer MG4Dash](#installer-mg4dash)
3. [Premiers pas](#premiers-pas)
4. [L'écran d'accueil](#lécran-daccueil)
5. [Les cartes et ce qu'elles affichent](#les-cartes-et-ce-quelles-affichent)
6. [Organiser l'accueil](#organiser-laccueil)
7. [Menu de raccourcis](#menu-de-raccourcis)
8. [Médias, radio et Android Auto](#médias-radio-et-android-auto)
9. [Pages : climatisation, énergie, véhicule, son, téléphone, trajets](#pages--climatisation-énergie-véhicule-son-téléphone-trajets)
10. [Réglages](#réglages)
11. [Apparence : thèmes, couleurs et luminosité](#apparence--thèmes-couleurs-et-luminosité)
12. [Profils](#profils)
13. [Avertisseur de radars](#avertisseur-de-radars)
14. [Mises à jour, sauvegardes et applis compagnons](#mises-à-jour-sauvegardes-et-applis-compagnons)
15. [Mode Entretien et retour à l'accueil SAIC](#mode-entretien-et-retour-à-laccueil-saic)
16. [Gestes](#gestes)
17. [Dépannage](#dépannage)
18. [Créer et proposer une carte d'accueil (widget)](#créer-et-proposer-une-carte-daccueil-widget)
19. [Compiler MG4Dash](#compiler-mg4dash)
20. [Remerciements, soutien et licence](#remerciements-soutien-et-licence)
21. [Récupération : écran bloqué sur le logo MG](#récupération--écran-bloqué-sur-le-logo-mg)

## Avant d'installer

| Il faut | Pourquoi |
|---|---|
| Une MG4 avec l'autoradio 1920 × 720 | L'affichage est conçu pour cet écran. |
| Une connexion de données dans la voiture (4G ou Wi-Fi) | Seulement pour la carte, la météo, les mises à jour et les données radars. Tout ce qui concerne la voiture marche hors ligne. |

**Firmwares pris en charge** : MG4Dash lit la version du firmware au démarrage et parle à la voiture comme ce firmware le permet. Une fonction que le firmware n'expose pas est masquée au lieu d'échouer.

| Firmware | État | Remarques |
|---|---|---|
| SWI69 | Testé chaque jour par l'auteur | Tout fonctionne, y compris la Radio intégrée (anciennement [MG4Radio](https://github.com/Skittle6938/MG4Radio)). |
| SWI131, SWI132, SWI173 | Bêta, même accès voiture que SWI69 | SWI173 signalé dans [#33](https://github.com/Skittle6938/MG4Dash/issues/33) et [#35](https://github.com/Skittle6938/MG4Dash/issues/35). |
| SWI68 | Bêta, testé par des utilisateurs ([#19](https://github.com/Skittle6938/MG4Dash/issues/19)) | Clim, charge, V2L, radio intégrée (via le pont) et aides à la conduite via le SDK du launcher d'origine. Confirmé sur R46, R59 et R67. |
| SWI133 | Bêta ([#13](https://github.com/Skittle6938/MG4Dash/issues/13)) | Comme SWI68 ; batterie et autonomie lues dans les propriétés de la voiture. Radio intégrée via le pont (confirmé sur R36). |
| SWI165 | Bêta, testé par des utilisateurs ([#28](https://github.com/Skittle6938/MG4Dash/issues/28), [#37](https://github.com/Skittle6938/MG4Dash/issues/37)) | Comme SWI68. Sur R11, radio intégrée via le pont (FM, AM, DAB+, combiné et volant). |
| SWI181 | Signalé par un utilisateur ([#198](https://github.com/Skittle6938/MG4Dash/issues/198)) | Pas encore reconnu par son nom : chaque fonction sert si la voiture y répond ; la clim répond par l'ancien SDK, comme sur SWI68. |
| Autres | Non testé | Envoyez le rapport de compatibilité (ci-dessous) pour aider à le prendre en charge. |

<details>
<summary>Ce qui change d'un firmware à l'autre, et comment aider à prendre en charge le vôtre</summary>

- **Limite de charge** (40 à 100 %) : sur tous les firmwares, pour les 64 et 77 kWh. La 51 kWh l'ignore, elle y est donc masquée. MG4Dash ne peut pas arrêter une charge à la place de la voiture : il est éteint quand la voiture est verrouillée.
- **Barres de réseau mobile** : il faut une T-box lisible, elles manquent donc sur les anciens firmwares.
- **Anciens firmwares** (SWI68, SWI133, SWI165) : le launcher d'origine ouvre son propre écran clim ; MG4Dash peut revenir devant (réglages de la carte clim).
- **La Radio intégrée** (anciennement l'appli séparée [MG4Radio](https://github.com/Skittle6938/MG4Radio), figée à la v1.6.6) est intégrée dans MG4Dash depuis la v2.0.0. Sur SWI68, SWI133 et SWI165 R11, un pont redirige la barre du haut, le combiné et le volant vers elle (désactivable dans Réglages radio › *Radio d'origine*, et coupé en mode Entretien).
- **Moteur web récent** (pour la carte Web app) : proposé sur les firmwares où il peut remplacer celui de la voiture.

Tous les firmwares MG4 connus partagent l'écran et la signature système : le même APK s'installe sur chacun.

Pour aider à prendre en charge votre firmware, ouvrez Réglages › **Système**, activez *Avancé*, touchez *Diagnostic* › *Lancer le test*, puis scannez le QR code avec votre téléphone. Il ouvre une [issue de compatibilité](https://github.com/Skittle6938/MG4Dash/issues/new?template=compatibility.md) pré-remplie avec un court rapport : versions, services de la voiture qui répondent et quelques mesures. Elle ne contient ni position, ni VIN, ni compte, et rien n'est envoyé automatiquement.

</details>

## Installer MG4Dash

1. **La première installation** : copiez le dernier `MG4Dash-<version>.apk` des [versions](https://github.com/Skittle6938/MG4Dash/releases) sur une clé USB, branchez-la dans la voiture, ouvrez le système Android de l'autoradio par son mode développeur et installez l'APK depuis la clé. L'activation du mode développeur dépend de la version de votre MG4 : la vidéo de Ciro « Kankunen » Cunato [Find and re-enable developer mode](https://youtu.be/vcSrf5ON90U) la montre ; sur un firmware ancien, faites d'abord la [mise à jour du firmware par clé USB](https://youtu.be/Vxz-bg7UuNo) (les deux vidéos sont aussi citées dans le [README de MG4Link](https://github.com/Skittle6938/MG4Link#updating-an-older-infotainment-firmware)). À la fin de l'installation, touchez **Ouvrir** dans l'installateur, ou ouvrez MG4Dash depuis la liste des applis. Ensuite, tout passe par les boutons de l'appli.
2. **Faites-en l'écran d'accueil** : dans MG4Dash, touchez la **roue dentée** de la barre, ouvrez l'onglet **Système** et touchez **Remplacer l'accueil SAIC** et confirmez avec **Remplacer**, puis répondez **Oui, garder** à *Garder MG4Dash comme accueil ?* dans les 30 secondes (sans ce toucher, l'accueil SAIC revient tout seul). MG4Dash s'ouvre maintenant au démarrage et avec le bouton Accueil de la voiture.
3. **Les mises à jour** viennent ensuite de l'appli elle-même : elle les cherche automatiquement, ou touchez Réglages › **Système** › *Rechercher les mises à jour*, puis *Installer* ([Mises à jour](#mises-à-jour-sauvegardes-et-applis-compagnons)).

**Rien n'est désinstallé.** *Remplacer l'accueil SAIC* empêche seulement l'accueil SAIC d'être l'écran d'accueil. L'appli du launcher SAIC reste installée, et son service continue de gérer la caméra, les sources audio et la barre système. Vous pouvez revenir en arrière à tout moment avec le [Mode Entretien](#mode-entretien-et-retour-à-laccueil-saic).

> [!IMPORTANT]
> **MG4Dash Rescue**, une petite appli compagnon, est installée par MG4Dash lui-même. Si MG4Dash est votre écran d'accueil et ne démarre pas, se fige ou plante sans arrêt, même juste après le démarrage de la voiture, Rescue le relance, et remet l'accueil SAIC en une ou deux minutes si cela ne suffit pas. Vous pouvez aussi toujours remettre l'accueil SAIC vous-même, même avec un écran figé : voir [Revenir à l'accueil SAIC sans l'écran](#mode-entretien-et-retour-à-laccueil-saic). Pendant qu'il optimise MG4Dash après une mise à jour, il affiche un écran *Mise à jour de MG4Dash…* aux couleurs de votre thème. Si MG4Dash n'est pas votre écran d'accueil, Rescue ne fait rien.

## Premiers pas

- **Le tuto des gestes** s'ouvre après la première installation et montre les gestes principaux en quelques étapes (*Passer* le ferme pour de bon). Revoyez-le dans Réglages › **Accueil** › *Revoir le tuto des gestes*. Refaites-le après chaque mise à jour stable : chaque version ajoute des gestes pas toujours faciles à deviner.
- **Appui long sur une carte** pour ses réglages. La plupart des réglages sont maintenant là où ils agissent : dans la fenêtre de la carte, pas dans la page Réglages.
- **Pincez l'accueil** à deux doigts pour choisir quelles cartes s'affichent où.
- **Glissez un doigt vers le bas depuis le haut** de l'écran pour le menu de raccourcis (antibrouillard, ESP, aides à la conduite, luminosité…).
- Touchez la roue dentée de la barre pour ouvrir les **réglages** de Dash ; un appui long dessus ouvre les réglages de la voiture.

> Les captures de cette page sont rendues sur PC avec des données simulées et les réglages par défaut, sauf mention contraire, à deux exceptions près : les cartes sont choisies pour en montrer le plus possible, et la barre latérale est l'étroite (*Barre latérale large*, activée par défaut sur une nouvelle installation, l'élargit d'un tiers). Elles montrent l'appli en anglais.

## L'écran d'accueil

![Écran d'accueil en mode clair](docs/screenshots/home_light.png)

L'accueil par défaut (style *Standard*, disposition *Complète*) affiche, de gauche à droite :

- **La barre** : Réglages, Android Auto, Téléphone, Climatisation, Énergie, Véhicule et Accueil, verticale côté conducteur par défaut. Chaque icône a aussi un appui long, voir [Gestes](#gestes).
- **Climatisation** : température de consigne et température extérieure (avec un flocon à 3 °C ou moins : risque de verglas), ventilation, marche, A/C, AUTO, ECO, diffusion de l'air et recyclage, et sièges et volant chauffants sur les voitures équipées.
- **Énergie** : % de batterie au dixième, autonomie, consommation moyenne, mode de conduite et jauge de régénération (*KERS*).
- **Application** : la carte OpenStreetMap qui suit la voiture, ou une autre appli de votre choix.
- **Météo** : prévisions pour la position de la voiture, par heure ou par jour, avec les icônes de connexion.
- **Média** : la source en cours, avec son image (avec MG4Radio, le logo de la station FM).
- **Puissance ou téléphone** : la carte en bas à droite ; balayez-la pour passer à la suivante (les installations mises à jour depuis une version précédente y gardent aussi *Bilan conso*).

MG4Dash est toujours en plein écran : la barre latérale SAIC et la barre du haut restent cachées, y compris pendant les appels. Pendant un appel, la barre verticale laisse un vide là où s'affiche la barre d'appel de la voiture, pour qu'aucune de ses icônes ne soit cachée.

Pour mettre une image à vous derrière les cartes, voir [Images de fond](#images-de-fond-et-écran-de-démarrage).

<details>
<summary>La carte Climatisation en détail</summary>

- Ventilation moins à la vitesse la plus basse : la clim s'éteint ; un appui long dessus passe directement à la vitesse la plus basse, et un appui long sur plus à la plus haute.
- Appui long sur **A/C** pour la clim intermittente : le compresseur tourne et se repose par cycles ; touchez A/C pour arrêter.
- Touchez la zone de température pour la page Climatisation.
- Appui long sur le bouton marche pour la [Clim maintenue](#clim-maintenue).
- **Appui long sur la carte** pour ses réglages : calibration de la température affichée (−5° à +5°, affichage seulement), durées des cycles de la clim intermittente et *Reprendre au trajet suivant* (activé par défaut ; désactivé, le cycle s'arrête avec le trajet), *Chauffage / clim sur la carte* (*Non*, *Texte seul*, *Texte et animation*), *Couleur de l'air toujours neutre*, *Clim au démarrage* (*Ne rien faire* par défaut, *Comme à l'arrêt*, *Toujours allumée*, *Toujours éteinte*), *Sièges et volant chauffants* (*Auto* montre ce que la voiture déclare avoir, ou suit le modèle de batterie sur les firmwares qui ne le disent pas ; *Oui* ou *Non* l'impose), *Clim maintenue*, et sur les anciens firmwares *Garder MG4Dash devant l'écran clim SAIC*.

</details>

<details>
<summary>La carte Énergie en détail : autonomie, sources de consommation et puissance en direct</summary>

La **barre d'autonomie** est verte, orange sous 30 % et rouge sous 15 % ; le % au départ du trajet y est marqué.

Une touche sur la moitié droite de la carte change la consommation affichée, et l'autonomie suit. Un petit logo indique laquelle est affichée :

| Logo | Consommation | Autonomie |
|---|---|---|
| éclair | depuis la dernière charge | énergie restante ÷ cette consommation |
| route | trajet en cours | idem |
| direct | le dernier km, glissant | idem, elle bouge davantage |
| voiture | celle que suppose l'autonomie de la voiture | l'autonomie de la voiture |

L'énergie restante est le niveau de charge × la santé estimée de la batterie × la capacité utile neuve (page Énergie). Une consommation pas encore connue (moins de 0,5 km) affiche « — ». L'énergie est mesurée chaque seconde à partir de la tension × le courant de la batterie, régénération déduite.

**Appui long sur la carte** pour ses réglages :

- *Puissance en direct dans la carte énergie* : une barre de puissance en direct remplace le mode de conduite et la jauge.
- *Tension et courant sous la barre de puissance*.
- La pile de la disposition Carte qui revient à la batterie quand la voiture est branchée.
- *Démarrer le V2L au branchement du câble*.
- *Enregistrer les recharges* (activé par défaut) et l'*Historique des recharges* (voir [Recharges](#recharges)).
- *Ouvrir la page de recharge au branchement d'un câble* et *Éteindre la voiture sur un chargeur lent* (une fois une charge AC commencée, en P) ; tous deux désactivés par défaut.

Pendant qu'une recharge ou un V2L débite, la carte affiche sa courbe en direct, avec un bouton Arrêter et le prix de la recharge.

![Puissance en direct dans la carte énergie, en roulant](docs/screenshots/home_energy_card_power_driving.png)

</details>

## Les cartes et ce qu'elles affichent

Chaque emplacement de l'accueil contient une ou plusieurs cartes ; un balayage sur un emplacement affiche sa carte suivante. Appui long sur une carte pour ses réglages.

| Carte | Ce qu'elle affiche | Appui long |
|---|---|---|
| **Climatisation** | Température, ventilation, air, sièges chauffants | calibration, clim intermittente, Clim maintenue |
| **Énergie** | Batterie, autonomie, consommation, mode de conduite, régénération ; la courbe en direct pendant la recharge | puissance en direct, tension et courant, V2L, historique des recharges, que faire au branchement |
| **Application** (carte) | Carte OpenStreetMap qui suit la voiture, ou une autre appli | zoom par défaut, couleurs de la carte, passage hors ligne, radar de pluie, panneau de guidage ; menu des applis |
| **Consommation** | Courbes de consommation par trajet, depuis la dernière charge ou sur 12 mois | périodes, consommation à l'arrêt, effacer la courbe |
| **Raccourcis** | Applis et actions Home Assistant | Réglages Home Assistant |
| **Web app** | Une page web de votre choix (un tableau de bord Home Assistant, ABRP…) | ses adresses |
| **Par heure / Par jour** | Prévisions Open-Meteo | modèle météo, ville de repli |
| **Bilan conso** | Énergie du trajet : conduite, clim et accessoires (anciennement *Trajet* ; plus sur l'accueil par défaut d'une nouvelle installation) | |
| **Puissance** | kW en direct, pic, moyenne ; effets à pleine accélération | MG4 XPower, effets et leur son |
| **Téléphone** | Contacts favoris ; touchez pour appeler | |
| **Derniers trajets** | Trajet en cours, trajets précédents, aujourd'hui | |
| **Conduite** | Mode de conduite, régénération, direction et pédale de frein du mode Perso, maintien de voie et alerte de collision, modifiables depuis la carte. Le maintien de voie ne propose que les modes de la voiture ; la conduite à une pédale est masquée sur les voitures qui ne l'ont pas | *Conduite à une pédale* : Auto / Oui / Non |
| **Avertisseur** | Limitation de vitesse et zones de radars ; les deux peuvent aussi s'afficher sur la carte Android Auto | [tout l'avertisseur](#avertisseur-de-radars) |
| **Guidage** | Guidage pas à pas de MG4Link / Headunit Revived, et les étapes prévues par Google Maps | |
| **Paroles** | Paroles de la chanson en cours, synchronisées quand c'est possible ; un toucher ouvre la vue karaoké | Wi-Fi uniquement, cache, décalage des paroles, pastille flottante et sa ligne précédente |
| **Chrono** | Chronométrage du 0-50, 0-100 et 80-120 km/h, 10 derniers essais et records | mode Sport et clim coupée pendant l'essai, historique, courbe de puissance de chaque essai |
| **Mémos vocaux** | Enregistre des mémos vocaux, même quand un autre écran est affiché | réécouter, renommer, supprimer, copier ou déplacer sur une clé USB, réglages d'enregistrement |
| **Android Auto** | L'image Android Auto du téléphone (la carte supplémentaire de MG4Link), avec votre vitesse, la limite et les zones de radars par-dessus si vous l'activez ; un toucher ouvre Android Auto | |
| **Flux d'énergie** | Puissance de la batterie en direct. Les flèches vont vers les roues en roulant et reviennent à la batterie en régénération, aux couleurs de la barre de puissance de la carte Énergie (vert en régénération et en recharge). L'essieu avant n'est dessiné que sur les voitures à transmission intégrale et s'allume quand la voiture la signale ; la régénération n'allume que l'essieu arrière. L'étiquette indique *Propulsion*, *Quatre roues motrices*, *Régénération* ou *À l'arrêt*. En recharge ou en V2L, la batterie se remplit d'un balayage montant. | *Pneus* : la pression et la température à chaque roue (désactivé par défaut) |
| **Voiture** | Votre voiture à vos couleurs, avec pressions et températures des pneus ; les clignotants clignotent, les feux stop s'allument au freinage et les roues tournent avec la vitesse, de profil dans le reflet au sol aussi ; un câble branché pour la recharge ou le V2L s'affiche dans la trappe | animations, couleurs et style |

Flux d'énergie, Derniers trajets, Conduite, Avertisseur, Guidage, Paroles, Chrono, Mémos vocaux et Android Auto ne s'affichent que là où vous les placez, depuis le mode édition de l'accueil.

<details>
<summary>La carte Android Auto</summary>

Avec [MG4Link](https://github.com/Skittle6938/MG4Link) et sa *Carte supplémentaire*, le téléphone dessine une seconde image Android Auto directement dans la carte, à sa taille exacte, tant que l'écran de MG4Link n'est pas devant. Un toucher ouvre Android Auto en plein écran. Tant que l'image n'est pas là, la carte dit pourquoi :

- *En attente d'Android Auto. Touchez pour l'ouvrir.*
- la carte supplémentaire va sur le combiné : choisissez *Autre appli* dans MG4Link (*Carte supplémentaire › Où l'afficher*) ;
- la *Carte supplémentaire* est désactivée dans MG4Link ;
- le téléphone n'envoie pas la carte supplémentaire ;
- *Nécessite une version récente de MG4Link*.

La carte demande MG4Link 2.2.8-beta13 ou plus récent ; les raisons ci-dessus viennent avec MG4Link 2.2.8-beta26 ou plus récent.

Votre vitesse, la limitation et les zones de radars peuvent s'afficher sur cette carte : voir [Vitesse et zone sur la carte](#vitesse-et-zone-sur-la-carte).

</details>

| | | |
|---|---|---|
| ![Carte Derniers trajets](docs/screenshots/card_trips.png) | ![Carte Avertisseur](docs/screenshots/card_radar.png) | ![Carte Guidage](docs/screenshots/card_nav.png) |

<details>
<summary>La carte Application : la carte, une autre appli, le plein écran et la fenêtre détachée</summary>

- **Carte** : suit la voiture, nord en haut ou cap en haut (touchez à nouveau le bouton de recentrage). Au repos, un balayage à un doigt change de carte ; touchez la carte une fois pour la réveiller (son contour s'allume), puis un doigt la déplace et deux doigts zooment. Sans connexion de données, la carte reste tant que la zone est en cache, puis l'accueil peut passer à la carte énergie (optionnel).
- **Radar de pluie** (*Radar de pluie*, désactivé par défaut, dans l'appui long sur la carte Application) : la pluie sur la carte, par RainViewer, rafraîchie toutes les 10 min quand la carte est affichée (un peu de données mobiles). Le *Zoom de la carte par défaut* se règle au même endroit avec − / +.
- **Une autre appli** : appui long sur la carte, puis choisissez la carte OpenStreetMap, une des 3 dernières applis ou *Autre application…*, par exemple ABRP ou Waze. Elle tourne en direct dans la carte et se repose et se réveille comme la carte.
- **Plein écran** : un double appui agrandit la carte sur tout l'écran ; un double appui, Accueil ou n'importe quel bouton de la barre la remet en place.
- **Fenêtre détachée** (désactivée par défaut) : dans le mode édition, *Double appui* réglé sur *Fenêtre* dans l'emplacement de la carte Application fait sortir la carte de son emplacement dans une fenêtre au-dessus de l'accueil. Appui long dessus › *Déplacer / redimensionner* pour la déplacer, tirer un coin ou un côté, ou utiliser deux doigts, puis OK.
- **Guidage pas à pas** : avec [MG4Link](https://github.com/Skittle6938/MG4Link) ou une autre appli basée sur Headunit Revived, la prochaine manœuvre s'affiche sur la carte. L'appli Android Auto d'origine ne donne pas cette information. *Panneau de guidage* (activé par défaut, appui long sur la carte Application) coupe ce panneau ; le guidage reste sur la carte Guidage. Quand MG4Link envoie aussi les étapes prévues par Google Maps, la carte **Guidage** les affiche sous le guidage : temps et distance de chaque tronçon, heure d'arrivée, batterie à l'arrivée et au départ, durée de charge. En place haute, toutes les étapes ; en place moyenne, la prochaine recharge, une ligne pour les étapes masquées et la destination ; en petite place, l'étape suivante. Un toucher sur la petite ou la moyenne carte ouvre le parcours complet.

| Planificateur de trajet VE dans la carte Application | Bandeau de guidage sur la carte |
|---|---|
| ![Planificateur de trajet VE dans la carte Application](docs/screenshots/home_map_app_planner.png) | ![Bandeau de guidage](docs/screenshots/home_map_layout_nav.png) |

</details>

<details>
<summary>Les cartes Consommation, Raccourcis et Web app en détail</summary>

- **Consommation** : une touche passe à la période suivante : depuis la dernière charge, trajet en cours, ou les 12 derniers mois. Le pointillé est la moyenne (énergie sortie de la batterie moins la régénération, sur la distance). *Régén* montre l'énergie récupérée et la part de la distance qu'elle a permis de parcourir.
- **Raccourcis** : applis ou actions Home Assistant (scripts, automatisations, scènes, portail, porte de garage…), de 4 à 32 selon la taille de l'emplacement. Touchez une case vide ou faites un appui long sur une case pour la changer. Un raccourci Home Assistant affiche son état en direct sous son nom ; une commande peut *Demander confirmation avant* dans une grande fenêtre avant d'être envoyée (portail, porte de garage…). L'adresse et le token Home Assistant sont dans l'appui long sur la carte › *Réglages Home Assistant*, ou Réglages › **Voiture** › *Home Assistant* : saisissez-les avec le clavier de Dash, ou importez-les depuis un fichier `mg4dash_ha.txt` à la racine d'une clé USB (l'adresse sur une ligne, le token sur une autre).
- **Web app** (désactivée par défaut) : placez-la dans le mode édition et touchez son option *Adresse web* pour sa liste d'adresses. Au repos, elle se comporte comme les autres cartes ; touchez-la une fois pour l'utiliser comme dans un navigateur. Dans la voiture, la page est affichée par *MG4Dash Web*, une petite appli embarquée dans MG4Dash (Android refuse les pages web à une appli ayant les droits système). Beaucoup de sites récents ont besoin du [moteur web récent](#mises-à-jour-sauvegardes-et-applis-compagnons).

| Consommation | Raccourcis |
|---|---|
| ![Carte Consommation](docs/screenshots/home_map_layout_consumption.png) | ![Carte Raccourcis](docs/screenshots/home_map_layout_shortcuts.png) |

</details>

## Organiser l'accueil

**Choisir les cartes de chaque emplacement** : pincez l'accueil à deux doigts, ou Réglages › **Accueil** › *Modifier la disposition et les widgets*. Chaque emplacement a son bloc, titré par sa taille (grand, moyen ou petit emplacement) :

- **Cartes | Média** : l'emplacement affiche ses cartes à tour de rôle, ou le média seul (le média prend alors les balayages pour ses sources et ses morceaux) ;
- touchez la tuile d'une carte pour l'y afficher ou l'en retirer ; le numéro d'une tuile donne l'ordre des balayages (une carte n'est qu'à un seul endroit à la fois, la clim comprise) ;
- sous les tuiles, les options de l'emplacement : l'appli de la carte Application, les adresses de la Web app, l'effet du *Double appui* (*Plein écran* ou *Fenêtre*), combien de temps une page reste réveillée après un toucher, et la *Barre de connexion* à cet endroit ;
- **Par défaut** remet la disposition d'origine ; **Terminé** ou la touche Accueil ferme le mode édition.

![Mode édition](docs/screenshots/edit_cards.png)

**Cartes proposées** : Réglages › **Accueil** › *Cartes proposées…* (avec *Avancé* activé) liste toutes les cartes, sur trois colonnes par ordre alphabétique. Décochez celles que vous n'utilisez jamais : elles quittent l'accueil et le mode édition, et reviennent à leur place si vous les recochez. Sur une nouvelle installation, *Bilan conso* est décoché ici : cochez-le pour le placer depuis le mode édition.

![Cartes proposées](docs/screenshots/cards_offered.png)

**Styles d'accueil** (Réglages › **Accueil** › *Style d'accueil*) :

- **Standard** : huit dispositions : *Complète* (par défaut), *Carte à droite*, *Carte à gauche*, *Carte au centre*, *Grand carré à gauche* ou *à droite*, *Bandeau en haut* ou *en bas*.
- **Grand affichage** : tout est un tiers plus grand, avec un contraste renforcé. Sept dispositions de deux à quatre emplacements (*Quatre* par défaut).
- **Épuré** : trois colonnes, rien sous 28 px, pas de cartes à choisir. Côté conducteur, la climatisation, la conduite et l'énergie, par glissement ou par les onglets (*Volet de gauche* les choisit, avec celle affichée au démarrage). Au centre, tout seul, la charge, l'image d'Android Auto pendant un guidage, le prochain virage ou les prévisions, et dessous l'heure, les connexions et la météo. De l'autre côté, le multimédia et, dessous, jusqu'à trois raccourcis : une application, une action Home Assistant, un contact à appeler ou une tuile du menu de raccourcis, avec l'état de la voiture (appui long sur leur place pour les choisir). La barre reste côté conducteur, large.
  - Dans le volet climatisation, un bouton passe par AUTO, A/C et A/C coupée (appui long pour l'A/C intermittente), et le suivant par les directions d'air. La ventilation affiche *AUTO* quand la voiture la règle. Appui long sur la température pour la calibrer et, sur les voitures équipées, masquer la ligne des sièges et du volant chauffants.
  - Par-dessus l'image d'Android Auto peuvent s'afficher votre vitesse, la limite et les zones de radars : voir [Vitesse et zone sur la carte](#vitesse-et-zone-sur-la-carte).

Dans **Réglages › Accueil › Présentation des pages**, choisissez **Selon l’accueil**, **Épuré** ou **Complet** séparément pour la clim, le téléphone, l’énergie et le véhicule. Par défaut, seul l’accueil Épuré ouvre ces pages en trois volets. Touchez les onglets du bas ou balayez le volet voulu. Les commandes restent côté conducteur.

![Accueil Épuré](docs/screenshots/home_simple.png)

| Clim, en trois volets | Énergie |
|---|---|
| ![Clim, en trois volets](docs/screenshots/simple_climate.png) | ![Énergie](docs/screenshots/simple_energy.png) |
| **Véhicule** | **Téléphone** |
| ![Véhicule](docs/screenshots/simple_vehicle.png) | ![Téléphone](docs/screenshots/simple_phone.png) |

| Grand affichage, *Quatre* | Standard, *Carte à droite* |
|---|---|
| ![Grand affichage, quatre emplacements](docs/screenshots/big_quad.png) | ![Standard, carte à droite](docs/screenshots/home_map_layout.png) |

La **barre** peut être verticale côté conducteur (par défaut), forcée à gauche ou à droite, ou horizontale en bas avec l'horloge ; *Barre latérale large* lui donne la barre et les icônes plus grandes du Grand affichage, environ un tiers plus larges (Réglages › **Accueil** › *Barre*). Elle est activée par défaut sur une nouvelle installation.

## Menu de raccourcis

![Menu de raccourcis](docs/screenshots/shortcuts_menu.png)

Glissez un doigt vers le bas depuis tout en haut de l'écran. Le panneau suit le doigt, sur tous les écrans de MG4Dash et sur les autres applis, Android Auto compris. Remontez-le ou touchez à côté pour le fermer.

- Chaque tuile envoie une commande et affiche l'état de la voiture : antibrouillard arrière, éteindre la voiture (refusé en roulant), ESP, aides à la conduite, dégivrage arrière, mode de conduite, et à ajouter : régénération, one pedal, clim, préchauffage batterie, limite de charge (64 et 77 kWh), volant chauffant, sièges chauffants gauche et droit (avec leur niveau), portes, verrou de charge, V2L, maintien de voie et ACC / TJA (une icône par mode, sur les voitures qui les ont), écran éteint, profil, radars, Wi-Fi, Bluetooth, mode remorque (voitures à radars de stationnement) et le son moteur de MG4Zorst s'il est installé. Les tuiles que la voiture ne gère pas ne sont pas proposées.
- **Appui long** sur le menu pour choisir ses tuiles. Dans ce mode édition, la barre de luminosité est une tuile à part : touchez-la pour masquer ou afficher la barre.
- **Luminosité de l'écran** sous les tuiles, avec **AUTO** (voir [luminosité](#apparence--thèmes-couleurs-et-luminosité)).
- Réglages › **Accueil** › *Menu de raccourcis* (activé par défaut, affiché avec *Avancé* activé, commun à tous les profils) cache aussi le bouton antibrouillard de MG avec une surcouche, à partir du prochain démarrage de l'autoradio, et rend son coin à la barre.

## Médias, radio et Android Auto

La carte média suit la source active de la voiture (radio DAB / FM, Bluetooth, USB, Android Auto, CarPlay) et les autres applis qui jouent de la musique sur l'autoradio.

- **Balayez** vers le haut / le bas pour la source suivante, à gauche / à droite pour le morceau suivant / précédent.
- **Touchez le nom de la source** pour le menu des sources : il ne liste que les sources disponibles maintenant.
- **Touchez l'image** pour ouvrir l'appli de la source (pour la Web app de MG4Dash, sa page) ; **appui long sur lecture / pause** pour la page Son.
- **Appui long sur la carte** pour ses réglages, par catégories : source et lecture au démarrage, *Pause en sortie du mode READY*, *Masquer la pochette*, les bandes de MG4Radio et les logos des stations FM.
- **Logos des stations** : avec MG4Radio, le logo de la station FM (et celui de la station DAB+) s'affiche sur la carte, *À droite* ou *En filigrane* ; les logos transparents ont un fond. Les options des logos règlent le pays FM (*Automatique* d'après la position, ou un pays), coupent leur téléchargement et montrent combien sont gardés, avec *Tout effacer*.
- **Ouvrir Android Auto de partout** : avec un téléphone connecté, glissez un doigt depuis le bord gauche ou droit de l'écran.

**Au démarrage** (appui long sur la carte média) : la *Source au démarrage* est *Automatique* par défaut (retour à la dernière source encore disponible), *Comme la voiture*, ou une source fixe. Une source fixe (Android Auto, Bluetooth ou USB) en retard ou qui se coupe revient sur la carte dès qu'elle est là depuis 5 s, sauf si vous avez choisi une autre source entre-temps. La *Lecture au démarrage* reprend *Comme à l'arrêt de la voiture*, *Toujours en pause* ou *Toujours en lecture*. La séquence de démarrage et le son de démarrage attendent que la voiture soit vraiment utilisée : écran allumé, et READY, ou une lecture que vous lancez vous-même (déverrouiller ou ouvrir une portière ne suffit pas). Ouvrir le coffre d'une voiture verrouillée ne fait rien jouer ([#133](https://github.com/Skittle6938/MG4Dash/issues/133)). *Pause en sortie du mode READY* (désactivée par défaut) met la lecture en pause quand la voiture quitte le mode READY ; elle reprend quand la voiture repasse en READY.

### Radio intégrée (anciennement MG4Radio)

Depuis la **v2.0.0**, la radio est directement intégrée dans MG4Dash ([MG4Radio](https://github.com/Skittle6938/MG4Radio) autonome s'arrête à la v1.6.6 ; vos favoris et réglages sont importés automatiquement).

- **Bandes et favoris** : DAB+ et FM (AM en option dans les réglages de la carte média). Bascule entre **Favoris** et **Toutes** les stations ; le volant, la carte média et ◀ ▶ suivent la liste active. Les favoris suivent leur station d'une ville à l'autre (codes/multiplex DAB+ et code PI RDS en FM).
- **Scan et réglage** : scan FM/AM avec liste en direct, rafraîchissement DAB+, et règle de fréquence manuelle avec les favoris marqués.
- **Logos de stations** : logos FM téléchargés une fois depuis la [collection FM-DX](https://tef.noobish.eu/logos/) (secours RadioDNS) grâce au code PI RDS et au pays de MG4Dash, puis mis en cache localement (10 Mo max). En DAB+, le diaporama s'affiche 5 min puis laisse place au logo.
- **Auto FM** (désactivé par défaut, Réglages radio › **DAB+**) : bascule sur une fréquence FM déjà entendue si le DAB+ coupe, puis retente périodiquement le DAB+.
- **Réception et combiné** : jauge de signal DAB+ sur 4 barres, noms de stations lisibles, et affichage optionnel du logo/pochette sur le combiné (`SWI68`/`SWI133`, compatible `com.allgo.app.androidauto.CLUSTER_YIELD`).
- **Apparence et réglages** : suit le thème sombre/clair/Auto, le style Doux/Classique et les 24 couleurs de MG4Dash. Sur `SWI68`/`SWI133`/`SWI165 R11`, l'onglet **Radio d'origine** gère le remplacement via le pont (coupé en mode Entretien).

| Favoris DAB+ | Favoris FM et règle | Mode clair (toutes les stations) |
|---|---|---|
| ![Radio intégrée DAB+](docs/screenshots/radio_dab.png) | ![Radio intégrée FM](docs/screenshots/radio_fm.png) | ![Radio intégrée mode clair](docs/screenshots/radio_light.png) |

### Paroles synchronisées

Placez la carte facultative **Paroles** depuis le mode édition de l'accueil. Quand un morceau n'est pas en cache, MG4Dash envoie son artiste, son titre et sa durée à LRCLIB pour trouver des paroles synchronisées ou simples. Les paroles téléchargées sont gardées en cache dans l'écran ; la taille du cache et l'option Wi-Fi uniquement sont dans les réglages de la carte (appui long), et les morceaux en cache restent disponibles hors connexion. Sur la radio (FM, AM, DAB), il n'y a pas de paroles. La taille du texte s'adapte à l'emplacement et à la chanson, la ligne suivante est aussi grande que la ligne en cours, et le *Décalage des paroles* (0,4 s en avance par défaut, par pas de 0,1 s) montre chaque ligne un peu avant qu'elle soit chantée. Dans MG4Control, créez un raccourci personnalisé avec **Envoyer un broadcast**, l'action `app.mg4dash.action.TOGGLE_LYRICS_OVERLAY` et MG4Dash comme appli cible pour afficher ou cacher la bulle de paroles flottante depuis un bouton du volant ou une bulle de raccourci.

<details>
<summary>Volant, autres applis et bouton Android Auto</summary>

- **Volant** : gauche / droite changent de morceau sur la source affichée, applis comprises. La voiture donne pourtant ces boutons à sa dernière source à elle (souvent la radio) ; MG4Dash remet la radio sur sa station et revient aussitôt à l'appli.
- **Les autres applis** qui jouent de la musique (MG4Link, SimpMusic…) sont proposées comme sources. Passer sur une appli lui envoie lecture, la quitter la met en pause.
- **Le bouton Android Auto de la barre** ouvre Android Auto d'origine, CarPlay ou une autre appli comme MG4Link : appui long dessus pour choisir.
- Avec **MG4Radio**, le DAB et la FM peuvent être deux sources séparées, et la bande AM peut être ajoutée là où la radio de la voiture l'a (appui long sur la carte média) : c'est alors une source de plus.
- Un **son au démarrage** à vous (un fichier audio d'une clé USB ou de la mémoire interne, 30 s et 20 Mo au maximum) peut jouer au démarrage de la voiture, avec son propre volume (Réglages › **Apparence** › *Son de démarrage*).

</details>

## Pages : climatisation, énergie, véhicule, son, téléphone, trajets

### Climatisation

![Page Climatisation](docs/screenshots/climate.png)

Le vrai tableau de bord de la voiture, avec l'air qui sort de ses bouches : orange quand ça chauffe, bleu quand ça refroidit, plus rapide quand la ventilation monte. Touchez le pare-brise, le visage ou les pieds pour choisir où va l'air. Les panneaux vitrés portent la température et la ventilation côté conducteur, et AUTO, A/C, ECO, recyclage et dégivrage de l'autre côté. Sur les voitures équipées, les sièges avant et le volant s'éclairent de leur chauffage, les sièges avec leur niveau ; un toucher sur le volant, ou sur le bouton en son centre, allume ou coupe son chauffage. Les boutons portent des icônes, de même taille dans toutes les langues. Un appui long sur l'image passe de la conduite à gauche à la conduite à droite. En thème clair, c'est une image de jour. Ouvrez-la depuis le bouton ventilateur de la barre ou la zone de température de la carte clim.

![Page Climatisation, thème clair](docs/screenshots/climate_light.png)

### Pop-up Climatisation au volant (SWI69)

Réglez l'appui court d'une étoile sur *Pop-Up Climatisation* (Réglages › **Voiture** › *Touches étoile*) : la pop-up de la voiture s'ouvre et le joystick droit règle la clim. MG4Dash y ajoute :

- **Centre** appuyé à nouveau en AUTO : retour au manuel avec les réglages d'avant ; maintenu : la clim s'éteint.
- **Directions maintenues** : désembuage du pare-brise (haut), dégivrage arrière (bas), recyclage / air automatique (gauche), A/C (droite). La pop-up, dessinée aux couleurs et au style de MG4Dash, allume la touche de chaque fonction active.

Tant que la pop-up est affichée, les étoiles n'ouvrent ni page ni Android Auto.

Réglages › **Voiture** › *Touches étoile* › *Joystick et popup clim MG4Dash* (activé par défaut) coupe ces ajouts et rend le joystick et la pop-up d'origine.

### Barre de volume

La barre en haut quand le volume change est celle de MG4Dash : moitié moins haute que celle de la voiture, avec son thème et ses couleurs ; on la fait glisser au doigt. Celle de la voiture est vidée pendant ce temps par une surcouche de SystemUI. Seulement avec MG4Dash comme écran d'accueil, et sur les versions de SystemUI dont la barre est connue (SWI69 R45, SWI132 R43, SWI173, SWI86 R14, SWI131 R27, SWI165, SWI68 R46 et R73, SWI133 R42) ; ailleurs, la barre de la voiture reste, et le rapport de compatibilité donne ce qu'il faut pour l'ajouter. L'activer ou la retirer peut faire clignoter une seconde les barres de la voiture. Réglages › **Voiture** › *Touches étoile* › *Barre de volume MG4Dash* (activée par défaut).

### Clim maintenue

Un mode camping, pour quand vous êtes absent ou que vous dormez dans la voiture : appui long sur le bouton marche de la clim. Activez-le d'abord dans les réglages de la carte clim (appui long sur la carte). Il fonctionne **maintenant** (pour une durée fixée ou sans limite) ou **à une heure fixée**, en une ou plusieurs fois.

- Après un compte à rebours, **MG4Dash verrouille lui-même les portes** : sortez et prenez la clé. Ne verrouillez pas avec la télécommande, qui éteint toute la voiture.
- Un grand écran d'état reste lisible depuis l'extérieur.
- Il s'arrête après la dernière période, à la fin de la durée fixée ou sous 20 % de batterie, et s'arrête dès que les portes sont déverrouillées ou que la voiture roule.
- **Ne laissez jamais un enfant ou un animal seul dans la voiture** : la clim peut s'arrêter à tout moment.

![Clim maintenue, écran d'état](docs/screenshots/climhold_screen.png)

### Énergie

![Page Énergie](docs/screenshots/energy.png)

Une voiture transparente avec sa batterie à sa vraie place, qui se remplit avec la charge. Le réchauffage de la batterie est posé juste au-dessus, la prise et le câble s'allument quand c'est branché. Autour : charge (marche / arrêt, limite de charge sur les 64 et 77 kWh, courant, temps restant, verrou du câble), charge programmée, V2L (avec ce qui reste avant l'arrêt automatique), et consommation par période avec la part de la conduite, de la clim, du chauffage de la batterie et des accessoires.

La limite de charge a aussi un curseur sur la batterie : glissez-le avec le doigt, une bulle montre la valeur, envoyée quand le doigt se lève. La batterie de l'accueil **Épuré** a le même curseur.

La ligne **batterie** sous la voiture estime la santé de la batterie : en roulant, MG4Dash mesure l'énergie prise à la batterie par rapport à la baisse du %, et à partir de 15 % de baisse donne une mesure datée de la capacité utile. Sa fenêtre (touchez cette ligne) règle le modèle de batterie et votre propre capacité neuve. C'est une estimation, pas une mesure officielle. MG4Dash reconnaît seul la batterie (51, 64 ou 77 kWh) d'après sa tension au repos, et la partage avec MG4Link ; choisir un modèle à la main dans l'une des deux applis le change dans l'autre. *Réinitialiser l’estimation* relance la mesure de santé.

### Recharges

Chaque recharge AC et DC et chaque session V2L est enregistrée (appui long sur la carte énergie › *Enregistrer les recharges*, activé par défaut) : sa courbe de puissance, les kWh, le temps de 10 → 80 %, le lieu (la borne la plus proche selon OpenStreetMap, sinon l'adresse) et le prix (par défaut le prix du kWh de la page Trajets ; au kWh, total payé ou gratuit pour une recharge donnée, demandé sur la carte au début d'une recharge rapide).

- **Pendant la recharge**, la carte énergie affiche la courbe en direct ; un toucher ouvre la page de recharge : puissance selon le niveau de batterie ou dans le temps, avec en pointillé la dernière recharge au même endroit, et un bouton pour lancer ou arrêter la charge. Avec la page Énergie en trois volets, ce bouton arrête la charge après confirmation, et sinon ouvre la page Énergie.
- **Page Énergie › Recharges** : la recharge en cours et les dernières ; *Tout l'historique* ouvre l'**Historique des recharges** : les sessions en cartes à faire glisser, filtrées en rapides, lentes ou V2L, et un calendrier du mois. Chaque session peut être renommée, chiffrée ou supprimée.

### Véhicule

![Page Véhicule](docs/screenshots/vehicle.png)

Votre voiture au centre, à vos couleurs : touchez-la pour l'autre vue (trois-quarts ou profil), appui long pour **Couleurs et style** (version, jantes, toit noir, couleurs MG et fun, livrées). Pression et température des pneus sous les roues. Comme sur la carte Voiture, les clignotants clignotent, les feux stop s'allument au freinage et les roues tournent à la vitesse de la voiture, dans le reflet au sol aussi en vue de profil. Une mention sous chaque valeur signale en ambre une pression sous 2,40 bar et en rouge sous 2,20 bar. Les alertes de la voiture s'affichent en rouge : « TPMS · À vérifier ». En haut à droite, le rapport engagé (P R N D), avec le témoin de frein de parking en P. Les feux de jour sont toujours doucement allumés ; feux allumés, en thème sombre, les phares, le feu arrière et la lumière sur la route devant s'allument aussi. À gauche, mode de conduite, direction et pédale de frein (mode Perso), récupération et conduite à une pédale, économie d'énergie, maintien de voie (seulement les modes que la voiture propose pour ce modèle), freinage d'urgence, régulateur (ACC ou TJA), reconnaissance des panneaux et alerte de somnolence, chacun se change d'un toucher, sur les voitures qui les ont. Un câble branché pour la recharge ou le V2L s'affiche dans la trappe, dans les deux vues. À droite, autonomie, trajets du jour, état de la voiture et applis en cours de l'autoradio (touchez la section autoradio). À droite de la voiture, un cadenas verrouille ou déverrouille les portes, et une bascule ferme (haut) ou ouvre (bas) toutes les vitres, avec Stop entre les deux et *C* (*Mémo* sur la page en trois volets) pour la position mémorisée ; les vitres descendent dans les portes de la voiture à mesure qu'elles s'ouvrent. Là où le firmware ne donne pas accès aux vitres, seul le cadenas reste.

![Page Véhicule, thème clair](docs/screenshots/vehicle_light.png)

### Son

![Page Son](docs/screenshots/sound.png)

Ouvrez-la depuis la page Véhicule ou par un appui long sur lecture / pause. La voiture y est vue de dessus, à vos couleurs, livrée, toit et version. Faites glisser le point sur la voiture pour la balance et le fader ; égaliseur 5 bandes avec les préréglages de la voiture ou votre propre courbe. Ce sont les réglages de la voiture elle-même.

### Téléphone

![Page Téléphone](docs/screenshots/phone.png)

Appels récents, contacts avec recherche et clavier, depuis le téléphone connecté en Bluetooth. Les numéros s'écrivent comme dans le pays de la voiture. L'écran téléphone de la voiture ne s'ouvre jamais de lui-même, que l'appel soit lancé depuis MG4Dash, depuis le téléphone ou reçu : l'écran où l'on était reste, et l'appel s'affiche en petite carte avec *Raccrocher* (un bandeau rouge en haut des écrans de MG4Dash sur certains firmwares). Touchez-la pour ouvrir cette page. L'appli téléphone de la voiture reste accessible par un appui long sur l'icône téléphone de la barre (et par le bouton de l'en-tête sur la page complète), et Android Auto garde son propre écran téléphone. En trois volets, la page montre aussi l'appel : *Répondre* et *Refuser* quand ça sonne, puis *Raccrocher* et sa durée. Une recherche en chiffres porte sur les numéros et sur les noms.

### Trajets

Chaque trajet avec sa distance, son énergie et sa consommation. Le bouton *Prix du kWh* donne son coût à chaque trajet. Ouvrez-la depuis la carte Derniers trajets.

## Réglages

Touchez la **roue dentée** de la barre. Les Réglages ont quatre onglets, et le dernier utilisé s'ouvre la fois suivante. À côté, l'interrupteur *Avancé* montre tous les réglages ou seulement ceux de tous les jours, avec le nombre de ceux que l'onglet cache ; chaque profil garde son choix. Il est coupé sur une nouvelle installation et activé après une mise à jour : rien ne disparaît. Vient ensuite le menu des profils (*Profil : Principal ▾*). Toutes les fenêtres ont le même design : un titre, des lignes groupées, des interrupteurs, une croix ronde en haut à droite, et un toucher à côté ou la touche Accueil les ferme.

| Onglet | Ce qu'on y trouve |
|---|---|
| **Accueil** | Style et disposition de l'accueil, modifier la disposition et les cartes, le tuto des gestes, la barre (position, barre large), présentation des pages ; *Avancé* : cartes proposées, menu de raccourcis, page ouverte au démarrage (pour chaque profil) |
| **Apparence** | Clair, sombre ou automatique, couleurs du fond et des boutons (24 chacune), luminosité, [images de fond et écran de démarrage](#images-de-fond-et-écran-de-démarrage), son de démarrage ; *Avancé* : nuit après le coucher du soleil, contour des panneaux, courbe de luminosité apprise |
| **Voiture** | Une ligne chacun, avec ce qui est réglé : climatisation, vitres, touches étoile, radars, énergie et recharge, batterie, média et radio, météo, Home Assistant |
| **Système** | *Langue et formats*, données 4G, remplacer l'accueil SAIC, Mode Entretien, mises à jour, sauvegarde des réglages ; *Avancé* : clavier MG4Dash, versions bêta, désinstallation, contenu de la sauvegarde, diagnostic (test de compatibilité, journal, stockage et *Nettoyer maintenant*, *Limiter les journaux du système d'origine*) |

| Accueil | Apparence |
|---|---|
| ![Réglages, Accueil](docs/screenshots/settings_home.png) | ![Réglages, Apparence](docs/screenshots/settings_look.png) |
| **Voiture** | **Système** |
| ![Réglages, Voiture](docs/screenshots/settings_car.png) | ![Réglages, Système](docs/screenshots/settings_system.png) |

**Les réglages d'une carte ou d'une page** (appui long sur la carte ; la plupart de ces fenêtres s'ouvrent aussi depuis Réglages › **Voiture**) :

| Réglage | Où |
|---|---|
| Calibration de la clim, clim intermittente, sièges et volant chauffants, Clim maintenue, clim au démarrage, couleur de l'air | Carte Climatisation |
| Puissance en direct dans la carte énergie, tension et courant, V2L, enregistrement et historique des recharges, que faire au branchement | Carte Énergie |
| Source et lecture au démarrage, pause en sortie du mode READY, masquer la pochette, bandes de MG4Radio, pays de la radio FM, logos des stations FM | Carte Média |
| L'appli du bouton Android Auto de la barre | Appui long sur ce bouton |
| MG4 XPower, effets à pleine accélération et leur son | Carte Puissance |
| Zoom et couleurs de la carte, masquer les boutons zoom, radar de pluie, panneau de guidage, passage au widget énergie hors ligne | Carte Application (appui long › roue dentée) |
| Consommation à l'arrêt, effacer une courbe | Carte Consommation |
| Modèle météo, ville de repli | Cartes météo |
| Adresse, token, test et import USB de Home Assistant | Carte Raccourcis |
| Tout l'avertisseur de radars | Carte Avertisseur |
| Prix du kWh | Page Trajets |
| Modèle de batterie, capacité neuve | Page Énergie › batterie |
| Mode de conduite et régénération repris par profil | Fenêtre du profil |

![Réglages de la carte Climatisation](docs/screenshots/climate_options.png)

<details>
<summary>Le clavier MG4Dash</summary>

Les champs de texte de MG4Dash utilisent son propre clavier à grandes touches (AZERTY en français, QWERTZ en allemand, QWERTY sinon). Appui long sur une lettre pour ses accents, appui long sur Maj pour la verrouiller, appui long sur Effacer pour vider le champ. La page de la carte Web app l'utilise aussi. Réglages › **Système** › *Clavier MG4Dash* (avec *Avancé* activé) revient au clavier d'Android.

</details>

<details>
<summary>Météo : recherche de ville et modèles</summary>

La météo suit la position de la voiture. Appui long sur une carte météo :

- *Ville de repli* (utilisée quand la position n'est pas connue) : *Position actuelle*, ou *Rechercher une ville…*, saisie avec le clavier de Dash.
- *Modèle météo* : *Automatique (recommandé)* choisit le meilleur modèle pour votre région ; vous pouvez aussi forcer Météo-France, européen (ECMWF), allemand (DWD), britannique (Met Office), américain (NOAA) ou canadien (GEM). N'en forcez un que si les prévisions sont souvent fausses.

Quand une mise à jour échoue (pas de connexion), les dernières prévisions restent jusqu'à 3 heures.

</details>

<details>
<summary>Données 4G</summary>

Réglages › **Système** › *Données 4G* montre les données 4G de la voiture ce mois-ci : le compteur repart le 1er, comme le forfait MG de 1 Go. Sa fenêtre les montre par usage (avec les lignes de MG4Link et de MG4Radio) et jour par jour, celles du Wi-Fi aussi, avec un menu *Mois* sur les 12 derniers mois, un *Seuil d'alerte*, *Remettre le compteur à zéro* et *Mises à jour seulement en Wi-Fi*.

</details>

<details>
<summary>Langue et formats</summary>

Réglages › **Système** › *Langue et formats* regroupe la *Langue* (*Automatique (comme la voiture)* ou l'une des neuf ; une langue choisie ne suit plus celle de la voiture), les *Unités*, l'unité de *Pression des pneus* et l'*Horloge* (12 h ou 24 h).

</details>

<details>
<summary>Vitres : les fermer en quittant la voiture</summary>

Réglages › **Voiture** › *Vitres*, là où la voiture donne accès aux vitres :

- *Fermer les vitres en partant* : après un trajet, quand la voiture quitte READY en P (ouverture de la portière conducteur). Elle s'arme après une *Vitesse atteinte* et / ou un *Temps en READY*, ferme après un *Délai avant fermeture*, avec un *Bip d'avertissement* facultatif et son volume. *Dernière fermeture* dit comment s'est passée la dernière. Si MG4Control ferme aussi les vitres, n'en gardez qu'un des deux actif.
- *Calibration des vitres* : seule la vitre conducteur donne sa position ; les trois autres sont actionnées pendant un temps fixé, 5 s dans chaque sens par défaut. *Calibrer* en chronomètre une (un appui sur une commande de vitre l'arrête), ou réglez ses temps de *Descente* et de *Montée* avec les flèches par 0,1 s ; *Par défaut* remet toutes les vitres à 5 s.

Les étoiles peuvent aussi ouvrir, fermer ou arrêter toutes les vitres, et la page Véhicule a les mêmes commandes.

</details>

## Apparence : thèmes, couleurs et luminosité

**Thème** (Réglages › **Apparence**) : **Auto (jour / nuit)** (par défaut, suit les feux de la voiture ; le réglage jour / nuit de la voiture ne compte qu'au démarrage, le temps de lire les feux), **Sombre** ou **Clair**. En Auto, *Nuit après le coucher du soleil* (activé par défaut) passe en sombre du coucher au lever du soleil à la position de la voiture, calculé sur l'autoradio. Le changement attend que les feux soient stables et se fait en fondu.

**Style** (Réglages › **Apparence**) : **Classique**, avec des contours et des angles serrés, ou **Doux**, sans contour, aux grands arrondis, les boutons allumés en fond plein. Sans choix, l'accueil Épuré est en Doux et les autres en Classique ; un choix vaut ensuite pour tous les accueils, pages et fenêtres, aux mêmes couleurs.

**Couleurs** : 24 fonds et 24 couleurs de boutons, les premières sur l'onglet et *Plus de couleurs…* pour toute la grille. Elles s'appliquent à toutes les pages et à [MG4Radio](https://github.com/Skittle6938/MG4Radio). Le vert batterie, l'orange chauffage, le cyan froid et le rouge alerte gardent leur sens.

### Images de fond et écran de démarrage

![Accueil avec une image de fond](docs/screenshots/home_picture.png)

Réglages › **Apparence** › *Image de fond · Sombre*, *Image de fond · Clair* et *Écran de démarrage* ouvrent chacun les images trouvées : fichiers JPG, PNG ou WebP à la racine de la clé USB ou dans son dossier `MG4Dash`, ou dans `Download/MG4Dash` dans la mémoire de la voiture. Celle que vous touchez est copiée dans MG4Dash et recadrée à l'écran de 1920 × 720, centrée et jamais déformée ; la clé peut ensuite être retirée. La première tuile (*Couleurs unies*, ou le *Logo MG4Dash* pour l'écran de démarrage) revient à celles de MG4Dash.

- Chaque profil a ses propres images ; une image qu'aucun profil n'utilise plus est supprimée. Elles font partie de la [sauvegarde des réglages](#mises-à-jour-sauvegardes-et-applis-compagnons).
- *Fond des widgets sur une image* : 0, 25, 50 (par défaut), 75 ou 100 %, noir en apparence sombre et blanc en apparence claire. La carte, la Web app, les cartes Android Auto, Guidage et Média restent opaques.

![Réglages, Apparence, les lignes des images](docs/screenshots/settings_look_pictures.png)

**Luminosité** (Réglages › **Apparence** › *Luminosité*) : *Intelligente* par défaut, *D'origine* est le mode automatique d'Android. Le capteur de lumière de la voiture ne donne pas de vraie mesure à Android : le mode intelligent estime donc la lumière extérieure à partir de la hauteur du soleil à la position de la voiture, de la couverture nuageuse des prévisions et des feux. Chaque correction faite avec la barre de luminosité du menu de raccourcis devient un point de sa courbe.

![Luminosité intelligente et sa courbe apprise](docs/screenshots/brightness_curve.png)

<details>
<summary>La courbe de luminosité en détail</summary>

Par défaut, la courbe donne 15 % la nuit, 35 % au crépuscule, 70 % par temps gris et 100 % en plein soleil. Laissez une correction 4 s et elle devient un point ; la courbe reste douce et croissante. *Voir la courbe ▾* l'affiche : faites glisser un point, touchez la courbe pour en ajouter un, sélectionnez un point puis *Supprimer ce point*. **Sombre | Clair** choisit la courbe affichée : chaque apparence et chaque profil a la sienne. Un appui long sur une partie vide du graphique efface cette courbe ou les deux.

</details>

## Profils

Vous pouvez créer jusqu’à cinq profils et les choisir en haut des **Réglages** ou depuis la tuile *Profil*. Dans **Gérer les profils**, touchez le nom du conducteur pour le renommer et cochez les catégories à appliquer. Sous **Téléphone associé**, choisissez un téléphone jumelé. L’interrupteur permet de suspendre ou de réactiver la sélection automatique du profil.

- **Tableau de bord** regroupe la disposition, les widgets, les raccourcis, l’apparence (images de fond comprises), les médias et les réglages radar. Décochez-le pour garder le tableau de bord à l’écran.
- Dash applique d’abord les **Aides à la conduite**, puis la **Conduite**, le **Tableau de bord** et enfin le **Confort**. *Conserver* laisse un réglage à sa valeur actuelle. *Lire les valeurs de la voiture…* permet de choisir celles à recopier. **Réappliquer le profil** rétablit les valeurs enregistrées.
- **Copier depuis…** copie les catégories choisies et garde les interrupteurs du profil destinataire. **Dupliquer le profil** copie les catégories et leurs interrupteurs. Le nouveau profil peut ensuite être associé à son propre téléphone.
- Dans **Réglages › Voiture › Touches étoile**, associez un appui court, long ou double sur **★ gauche** ou **☆ droite** à un profil, une page de Dash, *Basculer Android Auto*, l’ouverture, la fermeture ou l’arrêt de toutes les vitres, les sièges ou le volant chauffants (voitures équipées), ACC / TJA en alternance, le mode suivant du maintien de voie, une action Home Assistant si vous l’avez configuré, ou sur SWI69 à la [Pop-up Climatisation](#pop-up-climatisation-au-volant-swi69) (appui court seulement).

![Gestion des profils](docs/screenshots/profile_window_fr.png)

## Avertisseur de radars

Activez *Radars* dans Réglages › **Voiture**, avec sa tuile du menu de raccourcis, ou en plaçant la carte **Avertisseur** sur l'accueil (pincez l'accueil). La carte affiche la limitation de vitesse de la route et vous avertit dans les zones de radars, à partir des données [OpenStreetMap](https://www.openstreetmap.org/copyright) et, en France, de la liste officielle si vous l'activez. L'avertisseur fonctionne tant qu'il est activé, avec ou sans sa carte, et ses alertes s'affichent par-dessus Android Auto. Un appui long sur sa tuile ouvre ses réglages.

![Fenêtre de l'avertisseur de radars](docs/screenshots/radar_window.png)

**Appui long sur la carte** pour tous ses réglages, dans une seule fenêtre :

- **Seuils** : une alerte légère (orange) et une alerte forte (rouge) au-dessus de la limite, en km/h, en % ou mixte, réglées avec − et + ou saisies à la valeur près ; une correction de la vitesse GPS.
- **Affichage** : *Vitesse en couleur* sur la carte ; *Vitesse et zone sur la carte* (désactivé par défaut, [ci-dessous](#vitesse-et-zone-sur-la-carte)) ; et le *Bandeau par-dessus les applis*, affiché seulement quand on dépasse la vitesse dans une zone radar (alerte forte).
- **Sons** : un par alerte, parmi 9 sons ou aucun ; touchez la ligne d'un son pour son volume et sa répétition.
- **Trajets habituels** : *Préparer mes trajets habituels* télécharge à l'avance les zones dans un rayon de 5 à 50 km autour de la voiture, pour les avoir hors ligne.
- **Sources des radars** : *OpenStreetMap* (activé par défaut) et la *Liste officielle (France)* (désactivée par défaut), les radars fixes publiés par le ministère de l'Intérieur, téléchargés une fois par mois. Cette liste ne donne pas le sens : un radar présent seulement là est signalé dans les deux sens ; un radar présent dans les deux sources n'est signalé qu'une fois.
- **En roulant** : téléchargement en Wi-Fi uniquement, et fréquence de rafraîchissement d'une zone.
- **Stockage** : la place occupée, les données du mois, et *Vider*.

### Vitesse et zone sur la carte

![Vitesse, limite et zone radar sur la carte Android Auto](docs/screenshots/radar_on_map.png)

Activez *Radars*, puis appui long sur sa carte (ou Réglages › **Voiture** › *Radars*) › *Affichage* › *Vitesse et zone sur la carte*. Une petite bulle s'affiche alors en bas à gauche de la carte routière d'Android Auto sur l'accueil, dans la carte **Android Auto** et au centre de l'accueil **Épuré** pendant un guidage :

- **Votre vitesse** : blanche, orange un peu au-dessus de la limite, rouge nettement au-dessus, selon les seuils réglés pour l'avertisseur (elle reste blanche si *Vitesse en couleur* est désactivé).
- **La limitation**, en petit panneau à côté, grisé quand elle est estimée. Quand elle n'est pas connue, la vitesse s'affiche seule.
- **Une zone radar** : un cercle rouge et un petit radar tant que vous êtes dans la zone. L'emplacement exact du radar n'est jamais montré.

C'est MG4Dash qui la dessine par-dessus l'image : elle s'affiche donc avec Google Maps, Waze ou une autre appli, et pas dans Android Auto en plein écran. Toucher la carte marche comme avant. Il faut la *Carte supplémentaire* de MG4Link ([carte Android Auto](#les-cartes-et-ce-quelles-affichent)).

## Mises à jour, sauvegardes et applis compagnons

**Mises à jour** (Réglages › **Système**) : une ligne pour MG4Dash, MG4Radio et MG4Link, avec la version installée. *Rechercher les mises à jour* vérifie les trois à la fois ; une ligne qui a du nouveau reçoit son bouton *Installer*, qui affiche les notes de version et installe, même en roulant (seul le mode Entretien l'empêche). *Vérification automatique* (activée par défaut) cherche chaque jour tant que *Inclure les versions bêta* est activé (par défaut), ou une fois par semaine sans. Une nouvelle version officielle est aussi proposée sur l'accueil. Si la liste des versions de GitHub manque une nouvelle version, le tag le plus récent est utilisé à la place. Un téléchargement coupé par le réseau reprend là où il s'est arrêté ; *Réessayer* après un échec interroge GitHub à nouveau. Avec *Mises à jour seulement en Wi-Fi* (détail des données 4G), vérifications et téléchargements attendent le Wi-Fi. L'appli publiée est réduite avec R8 et ses images et sons sont compressés : environ 15 Mo.

**Sauvegarde des réglages** (Réglages › **Système**) : *Sauvegarder sur la clé USB* écrit tous les réglages, les profils, le son au démarrage, les images de fond et les adresses web dans `mg4dash_settings_AAAAMMJJ_HHMM.json` à la racine de la clé. *Inclure l'historique* (activé par défaut) ajoute les trajets, la consommation et la santé de la batterie (pas l'historique des recharges, qui reste sur l'autoradio) ; *Inclure le token Home Assistant* ajoute le token, en clair. *Restaurer…* liste les sauvegardes de la clé ; MG4Dash remplace ses réglages et redémarre.

<details>
<summary>MG4Radio, le moteur web récent et la désinstallation</summary>

- **[MG4Radio](https://github.com/Skittle6938/MG4Radio)** est désormais **directement intégrée dans MG4Dash** (la v1.6.6 autonome est archivée). Vos favoris et listes de stations sont importés automatiquement. Sur SWI68, SWI133 et SWI165 R11, le pont gère le volant et le combiné.
- **Moteur web récent** : une ligne de plus installe Chromium 138 à la place de la WebView de la voiture (Chromium 66), pour que les sites d'aujourd'hui s'ouvrent dans la carte Web app (ABRP, Waze…). C'est un téléchargement de 243 Mo depuis [MG4Dash-WebView](https://github.com/Skittle6938/MG4Dash-WebView), de préférence en Wi-Fi. *Remettre l'origine* remet le moteur de la voiture ; les données des sites sont perdues dans les deux sens.
- **Désinstaller** : *Désinstaller MG4Dash, MG4Radio ou MG4Link…* sur la même page, puis *Maintenir pour désinstaller*. Pour MG4Dash, il remet d'abord l'accueil SAIC, puis supprime MG4Dash, son appli de secours et tous ses réglages ; MG4Radio et MG4Link restent installés. Pour réinstaller MG4Dash ensuite, il faut refaire une [première installation](#installer-mg4dash), depuis une clé USB.

</details>

## Mode Entretien et retour à l'accueil SAIC

![Réglages, Système](docs/screenshots/settings_system.png)

Réglages › **Système** › **Mode Entretien** remet l'accueil SAIC en un geste, exactement comme avant : pour un passage chez le concessionnaire ou un problème.

- **Revenir à MG4Dash** : glissez **trois doigts** vers le bas depuis le haut de l'écran, sur l'accueil SAIC ou n'importe quelle appli, et touchez **Remettre MG4Dash** sur le petit bandeau. Choisir MG4Dash comme appli d'accueil dans les paramètres d'Android marche aussi.
- En Mode Entretien, rien de MG4Dash ne réagit : un raccourci ou une autre appli qui ouvre un de ses écrans le voit se refermer aussitôt.
- **Ouvert depuis la liste d'applis d'un autre launcher**, MG4Dash fonctionne comme une appli normale et l'accueil SAIC reste l'écran d'accueil.
- Si MG4Dash plante 3 fois en 3 minutes, l'accueil SAIC revient tout seul.

**Revenir à l'accueil SAIC sans l'écran** (figé ou qui ne répond pas), avec MG4Dash Rescue :

- **Attendre** : Rescue repère un accueil figé ou qui plante et remet l'accueil SAIC en une ou deux minutes.
- **Volant** : tenez **les deux boutons étoile ensemble pendant 10 secondes**. Cela marche dès le démarrage de la voiture, même si MG4Dash est figé.
- **Clé USB** : branchez une clé USB avec un fichier vide nommé `mg4dash_rescue.txt` à sa racine.

Après chaque retour, Rescue vérifie que le bouton Accueil ouvre bien l'accueil SAIC. Pour revenir à MG4Dash : trois doigts vers le bas › *Remettre MG4Dash*.

## Gestes

Les plus utiles ; le [tuto des gestes](#premiers-pas) les montre à l'écran.

| Geste | Où | Effet |
|---|---|---|
| Appui long | une carte | ses réglages |
| Pincement à deux doigts | l'accueil | choisir les cartes |
| Un doigt vers le bas depuis le haut | partout | menu de raccourcis |
| Un doigt depuis le bord gauche ou droit | partout | Android Auto, quand un téléphone est connecté |
| Appui long | bouton Android Auto | Android Auto, CarPlay ou une autre appli |
| Appui long | roue dentée | les réglages de la voiture |
| Balayage | un emplacement de cartes | carte suivante |
| Balayage haut / bas, gauche / droite | carte média | source suivante, morceau suivant / précédent |
| Double appui | carte Application, Web app | plein écran, ou fenêtre détachée |

<details>
<summary>Tous les gestes</summary>

- Appui long sur « Accueil » dans le dock du bas : applis installées. Appui long sur l'horloge : réglages de l'horloge ou du Wi-Fi.
- Barre : un appui sur Véhicule, Clim, Énergie, Téléphone ou la roue dentée ouvre la page de Dash, un appui long l'écran d'origine de la voiture, quel que soit le style d'accueil.
- Touchez la zone de température : page Climatisation. Appui long sur ventilation moins : vitesse la plus basse. Appui long sur A/C : clim intermittente.
- Appui long sur lecture / pause : page Son. Touchez le nom de la source de la carte média : menu des sources.
- Touchez un segment de la jauge de régénération : niveau de régénération ; appui long : conduite à une pédale, sur les voitures qui l'ont.
- Balayez la carte météo : par heure ↔ par jour.
- Appui long sur un raccourci : le modifier. Appui long sur un favori du téléphone : le changer.
- Toucher les icônes de connexion : le détail des connexions ; le panneau se ferme tout seul après 10 s sans toucher. Appui long : choisir lesquelles s'affichent (USB-A et USB-C sont masquées par défaut).
- Étoiles du volant : réglées dans Réglages › **Voiture** › *Touches étoile* (appui court, long ou double : une page, *Basculer Android Auto*, un profil, les vitres, la pop-up clim…). Une étoile laissée sur la caméra dans les réglages de la voiture ouvre la caméra 360.
- Carte Guidage en petite ou moyenne place : un toucher ouvre le parcours complet.
- Deux doigts vers le bas depuis le haut sur une autre appli : retour à l'accueil de MG4Dash. Trois doigts sur la projection de MG4Link terminent sa session.
- Carte Application ou Web app : un toucher la réveille (contour allumé) ; appui long : *Retour*, *Déplacer / redimensionner* quand elle est détachée, et ce qu'elle affiche.
- Bouton de recentrage de la carte : suivre à nouveau la voiture ; appuyez encore pour nord en haut ou cap en haut.

</details>

## Dépannage

<details>
<summary>« Phone is starting… » après une mise à jour</summary>

C'est l'écran d'attente d'Android lui-même, affiché pendant que MG4Dash est arrêté et optimisé après une mise à jour (environ 50 secondes). Un écran *Mise à jour de MG4Dash…* le remplace. MG4Dash revient tout seul.

</details>

<details>
<summary>MG4Dash ne démarre plus après une installation</summary>

MG4Dash Rescue le répare tout seul : il recompile et relance MG4Dash, et remet l'accueil SAIC si cela ne suffit pas. Si l'écran reste figé, tenez les deux boutons étoile pendant 10 secondes, ou branchez une clé USB avec un fichier `mg4dash_rescue.txt` vide ([détails](#mode-entretien-et-retour-à-laccueil-saic)). Pour supprimer MG4Dash : Réglages › **Système** › *Désinstaller MG4Dash, MG4Radio ou MG4Link…* (avec *Avancé* activé), puis *Maintenir pour désinstaller*.

</details>

<details>
<summary>L'accueil SAIC ou un choix de launcher s'affiche à la place de MG4Dash</summary>

Après une installation, Android peut demander quel accueil utiliser : choisissez MG4Dash puis *Toujours*. Après une boucle de plantages, le garde-fou de MG4Dash remet l'accueil SAIC ; ouvrez MG4Dash avec trois doigts vers le bas › *Remettre MG4Dash*.

</details>

<details>
<summary>Une fonction manque sur ma voiture</summary>

Le firmware ne l'expose probablement pas (voir [Avant d'installer](#avant-dinstaller)). Touchez *Lancer le test* (Réglages › **Système**, *Avancé* activé, *Diagnostic*) et scannez son QR code avec votre téléphone pour ouvrir l'issue qu'il prépare.

</details>

<details>
<summary>Signaler un bug avec le journal</summary>

MG4Dash garde son journal sur l'autoradio pendant 7 jours (20 Mo au maximum), malgré l'arrêt de la voiture, les redémarrages et les plantages. Les versions officielles ne gardent que les erreurs ; activez *Journal complet de MG4Dash* au même endroit avant de reproduire un problème. Réglages › **Système** › *Diagnostic* › *Journal* (avec *Avancé* activé) affiche les dernières lignes ; *Exporter sur la clé USB* écrit `mg4dash_log_AAAAMMJJ_HHMM.txt` avec le rapport de compatibilité, les relevés d'Android lui-même sur les plantages et blocages (ANR) de MG4Dash et sur les redémarrages du système, la pile complète du dernier plantage, puis le journal gardé. Au-delà de 20 Mo, il est compressé en zip, pour pouvoir être joint à une issue GitHub. *Éjecter la clé USB* avant de la retirer. Si la voiture refuse d'écrire sur la clé, le fichier va dans `Download/MG4Dash` de sa mémoire.

</details>

## Créer et proposer une carte d'accueil (widget)

Une **carte** (ou widget) est ce qui remplit un emplacement de l'accueil. Toutes les cartes suivent un même contrat : l'accueil les place, leur donne leur taille, les démarre et les arrête, et ouvre leurs réglages sur un appui long, de la même façon pour toutes. Vous n'écrivez que la carte.

### 1. En parler d'abord

[Ouvrez une issue](https://github.com/Skittle6938/MG4Dash/issues/new?template=feature.yml) avant de coder : ce que la carte affiche, en quoi elle aide en conduisant, ce qu'elle fait dans chaque taille et de quelles données elle a besoin (voiture, réseau, autre appli). On s'y met d'accord sur le comportement et les choix d'implémentation, pour que la pull request aille vite.

### 2. Les pièces à utiliser

| Pièce | Fichier | Rôle |
|---|---|---|
| `HomeCard` | `app/src/main/java/app/mg4dash/cards/HomeCard.kt` | Le contrat : `card`, `view`, `place()`, `shown()`, `options()`, et au besoin `optionsClosed()`, `framed` et `pausesWithHome` |
| `HomeSlots.Card` | `app/src/main/java/app/mg4dash/ui/HomeSlots.kt` | L'identité de la carte : id, nom, icône, tailles |
| `HomeCards.factories` | `app/src/main/java/app/mg4dash/cards/HomeCards.kt` | Une ligne qui crée la carte |
| `CardPlace` | `cards/HomeCard.kt` | La forme de son emplacement : `small`, `medium`, `tall`, `wide`, `big` |
| `CardScope` | `cards/CardScope.kt` | Ce que la carte suit quand elle est affichée, annulé quand elle est cachée |
| `CardPrefs` | `cards/CardPrefs.kt` | Ses réglages, clés `card_<id>_<nom>`, par profil et dans la sauvegarde |
| `CardKit` | `cards/CardKit.kt` | Marges, titre, tailles de texte, lignes, séparateurs, boutons, « Pas encore de données », aux couleurs du thème |
| `OptionsPopup` | `ui/OptionsPopup.kt` | La fenêtre de réglages de l'appui long : `toggle`, `check`, `choice`, `slider`, `stepper`, `action`, `note` |
| `Windows`, `Rows` | `ui/Windows.kt`, `ui/Rows.kt` | Toute autre fenêtre (`show`, `confirm`, `pick`) et ses lignes |
| `TemplateCard` | `app/src/testEmulator/java/app/mg4dash/cards/TemplateCard.kt` | Une carte complète à copier, rendue par les tests |

### 3. Pas à pas, avec la carte Guidage

La carte **Guidage** (`ui/NavCard.kt`) est un bon exemple réel : elle affiche le guidage pas à pas et les étapes du parcours envoyées par MG4Link, s'adapte à toutes les tailles et ne suit ses données que lorsqu'elle est affichée.

**a. Copiez le gabarit.** Copiez `TemplateCard.kt` dans `app/src/main/java/app/mg4dash/cards/VotreCarte.kt`. Il contient toutes les parties, dans l'ordre.

**b. Déclarez-la** avec une entrée dans `HomeSlots.Card` :

```kotlin
NAV("nav", R.string.wc_nav, R.drawable.ic_map, big = true, manual = true),
```

`big = true` si elle peut remplir un emplacement de deux colonnes ; `manual = true` pour qu'une nouvelle carte n'apparaisse que là où le conducteur la place.

**c. Enregistrez-la** avec une ligne dans `HomeCards.factories` :

```kotlin
Card.NAV to ::NavCard,
```

C'est tout le câblage : rien à changer dans `MainActivity` ni dans le mode édition.

**d. Implémentez le contrat.**

```kotlin
class NavCard(context: Context) : FrameLayout(context), HomeCard {
    override val card = HomeSlots.Card.NAV
    override val view: View get() = this

    // Size: read the shape of the place, never the screen
    override fun place(p: CardPlace) { form = formFor(p.size) }

    // Life: follow the data only while shown; everything stops when hidden
    private val follow = CardScope()
    override fun shown(on: Boolean) = follow.set(on) {
        launch { NavRepo.nav.collect { n -> show(n, n?.arrivalBattery, n?.stops.orEmpty()) } }
    }
}
```

- `place(p)` est appelé avant le premier affichage de la carte et quand elle change de place. Utilisez `p.small`, `p.medium`, `p.tall`, `p.wide` ; en Grand affichage (`p.big`), le texte est déjà plus grand tout seul.
- `shown(true)` : affichez tout de suite les données, puis suivez-les. `shown(false)` : arrêtez les collecteurs, minuteries et accès réseau. Il peut être appelé deux fois de suite.

**e. Réglages.** Rangez-les avec `CardPrefs` et affichez-les dans `options()`, comme le fait le gabarit :

```kotlin
private val prefs = CardPrefs(context, card)
private var showRange: Boolean
    get() = prefs.bool("show_range", true)
    set(v) = prefs.setBool("show_range", v)

override fun options(popup: OptionsPopup): OptionsPopup =
    popup.toggle(context.getString(R.string.vh_range), null, { showRange }) { showRange = it; render(CarBridge.state.value) }
```

> [!WARNING]
> `options()` est aussi appelé une fois à la construction de l'accueil, seulement pour savoir si la carte a des réglages. Cette fenêtre n'est jamais affichée : **ne lancez rien dans `options()`**. Ce qui vit dans la fenêtre (une boucle de rafraîchissement) démarre quand sa vue est attachée et s'arrête quand elle est détachée. Renvoyez `null` si la carte n'a pas de réglages : elle ne réagit alors pas à l'appui long.

**f. Textes.** Tout texte vu par le conducteur va dans `i18n/strings.psv` (clé, puis anglais, français, allemand, espagnol, italien, néerlandais, turc, tchèque, grec, portugais (Portugal)), puis :

```powershell
python i18n/gen.py
```

**g. Essayez-la dans l'appli.** Compilez la version émulateur, ou compilez la version voiture et installez son APK depuis une clé USB, puis pincez l'accueil et touchez votre carte dans un emplacement. Si elle n'apparaît pas dans le mode édition, vérifiez qu'elle est cochée dans Réglages › **Accueil** › *Cartes proposées…* (avec *Avancé* activé).

### 4. Réutiliser, pour un aspect et un comportement cohérents

- **Couleurs** : uniquement celles du thème, via `CardKit` ou `Themes.color(context, R.color.…)` : `text_value` pour les valeurs, `text_sub` pour les libellés, `text_title` pour le titre, `panel_border` pour les séparateurs, `accent_action` pour l'accent. Jamais de couleur fixe : les 24 fonds et accents, clairs et sombres, fonctionnent alors tout seuls.
- **Briques** : `CardKit.pad`, `CardKit.title`, `CardKit.text` (17, 44, 22 et 18 sp), `CardKit.row`, `CardKit.divider`, `CardKit.empty`.
- **Fenêtres** : `OptionsPopup` pour les réglages de la carte et `Windows` pour le reste, avec `Windows.confirm` pour une question. Elles apportent le titre, la croix ronde et les lignes ; pas de bouton *Fermer* ni *OK*.
- **Toucher** : rendez toute la carte cliquable (`isClickable = true`) pour qu'un balayage dessus change toujours de carte. Une touche peut ouvrir la page liée ; un appui long ouvre les réglages.
- **Données** : les données voiture depuis `CarBridge.state`, les médias depuis `MediaHub`. N'utilisez les données mobiles que lorsque la carte est affichée, et avec modération.
- **Sécurité** : rien à lire longuement ni à saisir en roulant, pas d'animation qui attire l'œil.

### 5. Les tests à ajouter

Couvrez ces états : **pas encore de données**, chargement, avec données, une erreur (réseau ou valeur voiture manquante), **chaque taille** acceptée, **affichée et cachée** (rien ne tourne quand elle est cachée), et sa fenêtre de réglages.

| Test | Ce qu'il vérifie |
|---|---|
| Un test unitaire de la logique de la carte (Robolectric, comme `HomeCardsTest`) | mise en forme, calculs, les états ci-dessus, `shown(false)` arrête tout |
| `CardGalleryShots` | rend chaque carte enregistrée dans chaque taille acceptée, en sombre et en clair, dans `app/build/screenshots/cards/` : rien à ajouter, il prend votre carte dans `HomeCards.factories` |
| `WindowsFitTest` | la fenêtre de réglages de chaque carte tient dans l'écran 1920 × 720, en normal et en Grand affichage |
| `CardOptionsTest`, `HomeCardsTest` | l'appui long ouvre la fenêtre ; la carte est bien celle listée ; ses clés de réglages suivent le profil |

Commandes, depuis la racine du dépôt :

```powershell
.\gradlew.bat testEmulatorDebugUnitTest
.\gradlew.bat testEmulatorDebugUnitTest -Pscreenshots --tests app.mg4dash.cards.CardGalleryShots
.\gradlew.bat testEmulatorDebugUnitTest --tests app.mg4dash.WindowsFitTest
python i18n/gen.py --check
```

La première lance tous les tests unitaires (sans captures) ; la deuxième écrit les images de votre carte dans `app/build/screenshots/cards/` ; la troisième vérifie sa fenêtre de réglages ; la dernière vérifie les traductions.

| La carte gabarit, dans un emplacement moyen, sombre | et clair |
|---|---|
| ![Carte gabarit, sombre](docs/screenshots/card_template_dark.png) | ![Carte gabarit, clair](docs/screenshots/card_template_light.png) |

### 6. La proposer

Ouvrez une pull request, une carte par PR, et indiquez-y :

- ce que la carte apporte et pour qui ;
- comment l'essayer (où la placer, de quelles données elle a besoin) ;
- quels tests vous avez lancés et leur résultat ;
- une capture si elle aide, depuis `app/build/screenshots/cards/` (sombre et clair).

La CI la compile, lance les tests et le lint, et vérifie les traductions. Les autres règles (clés de réglages, commentaires du code) sont dans [CONTRIBUTING.md](CONTRIBUTING.md) (en anglais).

## Compiler MG4Dash

```powershell
.\sign_platform.ps1                       # signed car build → dist\MG4Dash-<version>-dev.apk
.\gradlew.bat testEmulatorDebugUnitTest   # unit tests on the emulator flavour
.\gradlew.bat testEmulatorDebugUnitTest -Pscreenshots   # screenshots only → app\build\screenshots\
python i18n/gen.py                        # regenerate the translations after editing i18n\strings.psv
```

Installez l'APK signé dans la voiture depuis une clé USB, comme pour la [première installation](#installer-mg4dash).

La version voiture a besoin de la clé plateforme AOSP, qui n'est pas dans le dépôt (les applis de la voiture utilisent la même clé de test publique) :

```powershell
$u = "https://android.googlesource.com/platform/build/+/refs/tags/android-9.0.0_r61/target/product/security/platform.pk8?format=TEXT"
[IO.File]::WriteAllBytes("keys\platform.pk8", [Convert]::FromBase64String((Invoke-WebRequest $u -UseBasicParsing).Content))
```

Les versions publiées sont réduites, optimisées et renommées avec R8 ; ce qui est appelé par son nom garde son nom (`app/proguard-rules.pro`), et le fichier de correspondance de chaque compilation est gardé avec son exécution pour lire les rapports de plantage.

<details>
<summary>Organisation du projet</summary>

- `app/src/main/java/app/mg4dash/` : l'appli (Kotlin)
  - `cards/` : le contrat des cartes, leur liste et les briques
  - `car/` : l'accès à la voiture (`CarBridge`, `CarProps`, `LegacyCar` pour les anciens firmwares, `ReadyState`)
  - `energy/` : énergie mesurée chaque seconde, courbes de consommation, santé de la batterie
  - `media/MediaHub.kt` : lecteur actif et sources audio, séquence de démarrage, volant pour les applis
  - `radar/` : l'avertisseur de radars (données OpenStreetMap via Overpass, liste officielle française)
  - `settings/` : la page Réglages, les profils, la fenêtre Home Assistant, le rapport de compatibilité
  - `ui/` : les éléments de l'accueil, les fenêtres (`Windows`, `Rows`, `OptionsPopup`), les thèmes
  - `system/` : détection du firmware, mises à jour, lien avec Rescue, sauvegarde, Mode Entretien
- `app/src/car/` : manifeste voiture (`sharedUserId=android.uid.system`) et les `rescue.apk`, `web.apk`, `overlay_nofog.apk`, `overlay_hvacpopup.apk`, `overlay_volume_*.apk` embarqués
- `app/src/emulator/` : version sans l'uid système, avec des données simulées
- `rescue/` : MG4Dash Rescue, le filet de sécurité
- `web/` : MG4Dash Web, qui affiche la page de la carte Web app dans la voiture
- `overlay/` : les surcouches SystemUI qui cachent le bouton antibrouillard de MG, habillent la pop-up clim et vident la barre de volume de la voiture, compilées chacune à part par son propre `build.sh` (`overlay/nofog/`, `overlay/hvacpopup/`, `overlay/volume/`) dans `app/src/car/assets/`
- `i18n/` : les traductions (`strings.psv`) et leur générateur
- `keys/` : le certificat de test de la plateforme AOSP

`rescue/` et `web/` se compilent à part (`.\gradlew.bat :rescue:assembleRelease`, `.\gradlew.bat :web:assembleRelease`), sont signés avec la clé plateforme, et leur APK est commité dans `app/src/car/assets/`. Augmentez la version dans `system/Rescue.kt` ou `system/WebViewer.kt` avec celle du module, pour que MG4Dash installe la nouvelle.

</details>

<details>
<summary>GitHub Actions</summary>

- **PR check** : tests unitaires, versions émulateur et voiture, lint Android, traductions et progression de version. Son résumé liste les résultats des tests, les remarques du lint et la taille des APK.
- **R8 smoke test** : ouvre chaque page de la version réduite dans un émulateur Android 9 ; le moindre plantage le fait échouer.
- **UI previews** : rend des écrans représentatifs en sombre, en clair et en grand affichage, plus l'animation de démarrage.
- **Publish beta** : lancé à la main sur `main` avec un numéro de version et des notes. Il teste, lance le test R8, garde le fichier de correspondance R8 avec l'exécution, signe et publie une préversion. *dry_run* compile et vérifie sans publier.
- **Security** : vérifie les permissions de l'appli par rapport à une liste autorisée et cherche des secrets (bloquant), plus une analyse du code et des dépendances vulnérables connues.
- **Housekeeping** : ne garde publiées que les bêtas les plus récentes et supprime les branches déjà fusionnées.

</details>

## Remerciements, soutien et licence

- [MG4Control](https://github.com/SliDeeN/MG4Control) (SliDeeN) : le chemin de l'API voiture A9.
- [MG4-Custom-Launcher](https://github.com/adammcdonagh/MG4-Custom-Launcher) (adammcdonagh) : les pochettes Bluetooth, les clés de test AOSP et le SDK du launcher d'origine sur SWI68.
- [MG4_Simple_Launcher](https://github.com/Tommasov/MG4_Simple_Launcher) (Tommasov) : notes sur le service d'adaptation véhicule des autres firmwares.
- Cartes et données radars © contributeurs [OpenStreetMap](https://www.openstreetmap.org/copyright) ([ODbL](https://opendatacommons.org/licenses/odbl/)), via osmdroid et l'[API Overpass](https://wiki.openstreetmap.org/wiki/Overpass_API). Liste officielle des radars en France : ministère de l'Intérieur, [data.gouv.fr](https://www.data.gouv.fr/), Licence Ouverte. Météo par [Open-Meteo](https://open-meteo.com/).

**Soutien** : MG4Dash est gratuit et le restera. S'il vous est utile, vous pouvez laisser quelques euros sur [Ko-fi](https://ko-fi.com/skittle6938). Entièrement facultatif, merci !

**Licence** : logiciel libre sous [GNU General Public License v3](COPYING) ou ultérieure, pour toutes les versions publiées. Une partie de la détection du firmware et du code clim des anciens firmwares est adaptée de [MG4Control](https://github.com/SliDeeN/MG4Control) (GPL v3 ; code plus ancien sous licence MIT, notice dans [licenses/MG4Control-MIT.txt](licenses/MG4Control-MIT.txt)). Les requêtes à MG iSMART suivent [saic-python-client-ng](https://github.com/SAIC-iSmart-API/saic-python-client-ng) (licence MIT, notice dans [licenses/saic-python-client-ng-MIT.txt](licenses/saic-python-client-ng-MIT.txt)). Projet personnel, sans lien avec SAIC / MG. Utilisation à vos risques.

<details>
<summary>Annexe : capacités de batterie de la MG4 utilisées par défaut</summary>

L'énergie utile la plus probable d'une batterie neuve, mesurée de 100 % jusqu'à l'arrêt de la voiture :

- **51 kWh LFP : environ 50 kWh** ; de 100 % à 0 % affiché : environ 49 kWh.
- **64 kWh NMC : environ 62,5 kWh** ; de 100 % à 0 % affiché : environ 61 kWh.
- **77 kWh NMC : environ 74,5 kWh** ; de 100 % à 0 % affiché : environ 72,5 kWh.

MG4Dash reconnaît la batterie d'après sa tension au repos après quelques lectures ; un modèle choisi à la main sur la page Énergie › batterie l'emporte.

Pour l'autonomie, fiez-vous aux valeurs « 0 % affiché » : ce sont celles que MG4Dash utilise par défaut. Vous pouvez régler les vôtres sur la page Énergie › batterie.

</details>

## Récupération : écran bloqué sur le logo MG

Si l'écran reste sur le logo MG à chaque démarrage, Android ne finit jamais de démarrer, et rien de ce qui est installé ne peut aider : ni MG4Dash Rescue, ni sa clé USB, ni les deux étoiles. Le **mode sans échec** d'Android permet de récupérer l'écran : pour un démarrage, il désactive toutes les applis installées.

1. Brancher un clavier USB qui a une touche **Volume bas** sur la prise USB-A (la plus grande, rectangulaire).
2. Redémarrer l'écran en maintenant le bouton **Accueil** de la voiture.
3. Dès qu'il redémarre, appuyer encore et encore, vite, sur la touche **Volume bas** du clavier, pendant environ 30 secondes. Sur certaines voitures, cela ne marche qu'en gardant la touche enfoncée : essayer les deux. Si Volume bas partage sa touche avec une autre fonction (souvent F2 ou F3), tenir **Fn** en même temps.
4. *Mode sécurisé* doit alors s'afficher en bas à gauche de l'écran. Sinon, recommencer de l'autre façon (appuis répétés, ou touche gardée enfoncée), puis avec un autre clavier.
5. En mode sans échec, ouvrir les paramètres d'Android de la même façon que pour la [première installation](#installer-mg4dash), désinstaller l'appli en cause ou MG4Dash, puis redémarrer la voiture normalement.

Seule la touche multimédia du clavier fonctionne : l'écran ignore les lettres des claviers USB (le S ne fait donc rien), et Android ne lit pas encore les boutons de volume de la voiture à ce moment du démarrage.
