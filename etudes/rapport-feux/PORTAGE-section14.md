## 14. Rapport, frein de parking et feux sur la page Véhicule (27/11, maquette, accord de owner à 16 h : « les deux oui »)

Maquette : `apercu/rapport-frein-parking.jpg`, `apercu/feux-voiture.jpg`, code dans `src-v4/app.js` (`gearBox`, `LAMPS`, `lamps`) et `src-v4/page.tpl.html` (`.gr`).

**Rapport.** Lu par `ReadyState.gearRaw()` (1 = P, 2 = R, 3 = N, 4 = D), toutes les 500 ms à 1 s, hors du fil principal. Bloc en haut à droite de la scène (`CarStage`), miroir du nom de la voiture : titre « RAPPORT » (style des titres, 15 sp), puis les lettres P R N D, 38 dp de large ; la lettre active en blanc (couleur des valeurs en thème clair), 34 sp, soulignée d'un trait de 3 dp couleur d'action ; les autres 26 sp, gris atténué. Ce n'est pas une commande : pas de fond, pas de pastille. Valeur illisible ou autre : le bloc entier est caché.

**Frein de parking.** La voiture ne donne pas son état. Le témoin (P) rouge (42×30 dp, à gauche des lettres) est allumé si et seulement si le rapport est P (la MG4 serre son frein électrique en P). Un frein serré à la main en N ou D n'est pas vu. Pas de texte « frein serré ».

**Feux.** `VEH_SIDE_LGHT` (557880099) par `CarProps.readAny` : 0 = éteints, autre = allumés (comme `SmartBrightness.readLights()`). Dessin par-dessus la voiture, en pixels de l'image, fusion additive :
- feux de jour (toujours, deux thèmes, léger) : trait flou sur les bandes, opacité 0,38 ; profil (150,323)→(305,286), 3/4 (372,370)→(545,340) ;
- feux allumés, thème sombre seulement : bandes plus fortes (0,8), halo blanc sur les projecteurs (profil (178,324), (204,318) ; 3/4 (390,386), (418,384), (448,381)), halo rouge sur le feu arrière (profil (1715,239), 3/4 (1421,233)), tache de lumière au sol loin devant, dans l'axe de la voiture, jamais au pied du pare-chocs (owner, 27/11 16 h : « bien plus loin dans l'axe de la voiture ») : ellipse en dégradé, profil centre (−115,650) rayons 170×22 ; 3/4 centre (−20,704) rayons 225×46 tournée de −9°. Elle sort en partie de la scène : fondu de 50 px d'image au bord gauche de la scène.
