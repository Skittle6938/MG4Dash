# Page clim : volant et sièges chauffants (29/11/2026)

Validé par owner le 29/11 à 11 h 26 (« ok »), avec trois consignes :
- halo du volant aux **bords très fondus** et **orange léger**, juste assez pour montrer que le volant chauffe ;
- **pas de bouton pour le volant** : un appui n'importe où sur le volant, même au milieu, l'allume ou l'éteint ;
- tout pareil en **conduite à droite**.

## 1. Images du tableau de bord, plus hautes

`cabin_l_tall.webp`, `cabin_l_day_tall.webp`, `cabin_r_tall.webp`, `cabin_r_day_tall.webp` : 2400 × 1400.

- `l` = conduite à gauche, `r` = conduite à droite (image miroir), `_day` = thème clair.
- Les lignes 0 à 899 sont les images actuelles `cabin_*.webp` (2400 × 900), au pixel près à la compression. Tous les repères déjà posés (aérateurs, écran, etc.) restent valables.
- Les lignes 900 à 1399 montrent les deux assises des sièges avant.

Cadrage de la maquette, sur l'écran 1920 × 720 : image à l'échelle 0,62, affichée à partir de sa ligne 230. Un point (x, ligne) de l'image tombe à l'écran en (256 + 0,62 × x ; 76 + 0,62 × (ligne − 230)). Fondu de 150 px sur les côtés et de 70 px en haut vers le fond de la page.

## 2. Calques de chauffe

Douze PNG blancs dont l'alpha est la quantité de chaleur : `cabin_{l,r}{,_day}_heat_{wheel,seat_l,seat_r}.png`. Chaque calque est recadré ; sa position dans l'image est dans `heat.json` (`[x0, y0, x1, y1]`).

- `seat_l` = siège à gauche de l'écran, `seat_r` = siège à droite de l'écran, quel que soit le côté de conduite. En conduite à gauche le conducteur est `seat_l`, en conduite à droite c'est `seat_r`.
- Un calque par image (jour et nuit), car l'alpha suit le relief de l'image : coutures et grain restent visibles.

Règle d'affichage, additive comme les teintes de carrosserie :

    pixel = image + alpha × couleur × niveau     (borné à 255)

- couleur de chauffe : (255, 122, 24) ;
- sièges, niveaux 1, 2, 3 : 0,36 ; 0,62 ; 0,92 ;
- volant : 0,27 (léger, à la demande de owner ; ne pas monter).

Le fondu des bords du volant est déjà dans le calque : demi-force sur le bord de la jante, plein à 4,5 px à l'intérieur, nul à 3,5 px à l'extérieur. Rien à flouter en plus. Le calque contourne les boutons du volant. Tracé retouché avec owner le 29/11 vers 11 h 45 sur un gros plan annoté (jonctions des branches et bas du volant couverts, baguette chromée comprise ; bord extérieur resserré en haut à droite et en bas à droite). Dernière retouche à 11 h 51 (halo jusqu'au bord de l'écran du combiné et des boutons de droite), puis validé par owner : « c'est bon ».

En thème sombre la maquette assombrit un peu l'image (× 0,86, teinte chaude 1 ; 0,965 ; 0,93) avant d'ajouter la chaleur. C'est un choix de maquette, facultatif.

## 3. Commandes

- **Volant** : aucun bouton. Zone d'appui = tout le volant, moyeu compris : polygone `wheel_tap` de `heat.json` (contour extérieur de la jante, en pixels de l'image). Un appui bascule marche / arrêt.
- **Sièges** : une pastille par siège avec trois barres (0 à 3), centrée dans la maquette sur le point image (690 ; 1165) à gauche et (1710 ; 1165) à droite. Un appui sur l'assise elle-même peut faire la même chose.

## 4. Aperçus

- `apercu-clim-chauffage.jpg` : la page entière (thème sombre allumé, tout éteint, thème clair).
- `volant-zoom.jpg` : le volant de près, sombre et clair.
- `apercu-gauche-droite.jpg` : conduite à gauche et à droite, sombre et clair.
