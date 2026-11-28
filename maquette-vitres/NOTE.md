# Vitres et verrouillage sur la page Véhicule (maquette validée par owner le 28/11/2026)

Aperçu : `maquette-validee.jpg` (vue 3/4 puis profil). Maquette en ligne : https://claude.ai/artifact/1hiPtW5iTdqjYmHhUBxRkY (page Véhicule, boutons « Vitres… » et « Déverrouiller » sous l'écran).

## 1. Les vitres, sur la voiture elle-même
Pas de carte ni d'étiquette. La vitre descend dans la porte. Fermée, rien n'est dessiné : la voiture est comme aujourd'hui.

Masques : `s_win_f.png`, `s_win_r.png` (profil, 1840×680), `q_win_f.png`, `q_win_r.png` (3/4, 1600×720). Blanc, alpha = la vitre. Même repère que les images de la voiture (`s0_*`, `q0_*`), rendus depuis le modèle 3D ; valables pour les deux carrosseries. Côté visible = côté gauche : `f` = avant gauche, `r` = arrière gauche. Les vitres de droite ne se voient pas sur la voiture (elles sont dans la bascule, voir 2).

Boîtes des vitres en pixels d'image (x0, y0, x1, y1) : profil avant 719,59,1055,226 ; profil arrière 1088,59,1403,205 ; 3/4 avant 836,113,1037,254 ; 3/4 arrière 1054,111,1248,230.

Pour une vitre ouverte de p (0 = fermée, 1 = ouverte), M = son masque, d = p × (hauteur de sa boîte + 6) pixels d'image, vers le bas :
- p < 0,02 : rien ;
- partie ouverte = M moins (M décalé de d) : aplat `#03050A` à 92 % (éteint les reflets de la vitre) ;
- vitre restante = M ∩ (M décalé de d) : dégradé vertical bleu clair très léger, rgba(150,205,255) de 7,5 % en haut à 3 % en bas (sur la hauteur de l'image) ;
- bord haut de la vitre = M ∩ ((M décalé de d) moins (M décalé de d + 1,5 px écran)) : `#C4DCF7` à 34 %, sans halo ;
- p ≥ 0,97 : seulement l'aplat sombre.
owner a demandé deux fois de foncer : la vitre et son trait doivent rester à peine visibles (« discret et joli »). Ne pas éclaircir.

## 2. Les commandes, à droite de la scène
Colonne de 88 dp collée au bord droit de la scène, haut à 112 dp (sous le bloc « Rapport »), éléments centrés :
- bouton rond 58 dp : cadenas (icône 26 dp, trait 1,8). Fond `panel_raised` à 90 %, bord 1,5 dp `panel_border`, icône `#E8EEF8`. Un appui verrouille ou déverrouille.
- dessous, un mot en 13 sp `text_sub` : « Verrouillé » ou « Déverrouillé » (marge 6 dp au-dessus, 16 dp dessous).
- bascule verticale, 58 dp de large, coins ronds (rayon 29), même fond et bord : chevron vers le haut (zone 58×54 dp) = tout fermer ; au milieu quatre petits carreaux ; chevron vers le bas (58×54 dp) = tout ouvrir.
- les quatre carreaux : grille 2×2, chacun 10×16 dp, rayon 3, bord 1,5 dp `#8C9AB5`, écart 5 dp entre colonnes et 4 dp entre lignes, rempli par le bas en `#DCEBFF` sur (1 − p) de sa hauteur. Ordre : avant gauche, avant droite / arrière gauche, arrière droite.
- dessous, 13 sp : « Vitres » si tout est fermé, sinon « 1 ouverte », « n ouvertes ».

États actifs (déverrouillé ; au moins une vitre ouverte) : **couleur d'accentuation choisie dans l'appli**, pas d'orange (owner, 28/11). Pour le cadenas : icône, bord et léger halo (14 dp, 32 %) ; pour les deux mots d'état : le texte.

## 3. Place de la voiture
Dans la maquette validée la voiture est décalée de 30 px vers la gauche (à l'échelle 1920×720), dans les deux vues, pour équilibrer l'espace avec la colonne de commandes. Les pressions des pneus et les feux suivent la voiture.

## 4. Limites dites à owner
Seule la vitre conducteur donne sa vraie position ; les trois autres sont estimées. Sur la voiture, on ne voit que le côté gauche.

## 5. Voir à travers les vitres ouvertes (ajout du 28/11, 15 h 25, demande de owner)
owner : « En thème clair quand les vitres sont ouvertes on doit voir à travers la voiture en vue de profil et en vue 3/4 on devrait voir un peu l'intérieur de la voiture, en tout cas plus clair qu'actuellement ». Aperçu : `vitres-ouvertes-apercu.jpg`.

Calques rendus depuis le modèle 3D (vitres gauches retirées, habitacle éclairé par une lampe douce sous le toit, vitres droites en teinte légère) :
- `s_winin_day.png`, `s_winin_night.png` : profil, à poser en (698, 57) de l'image 1840×680 (734×222) ;
- `q_winin_day.png`, `q_winin_night.png` : vue 3/4, à poser en (786, 103) de l'image 1600×720 (505×206).
RGBA, alpha droit. L'alpha est partiel là où on voit le fond à travers la voiture (vitres du côté opposé, teintées), plein sur les sièges, les appuie-tête, les montants et les garnitures. Hors des vitres le calque est vide. `day` pour le thème clair, `night` pour le thème sombre (même géométrie, lampe plus faible). Aucune peinture de carrosserie dedans : valable pour toutes les couleurs, livrées et les deux carrosseries.

Fusion, à la place de l'aplat `#03050A` de la section 1 : avec O = M moins (M décalé de d), la partie ouverte,
résultat = voiture × (1 − O) + (calque posé sur le fond de la scène) × O.
En pratique : dessiner la voiture dans un calque à part, y effacer O (DST_OUT), puis dessiner par-dessus le calque `winin` découpé par O (DST_IN sur une copie, ou un shader) ; le fond de la scène apparaît là où le calque est transparent. Le reste ne change pas : vitre restante à peine teintée, trait léger sur son bord haut.

Non traité : le reflet de la voiture sous la vue de profil (le laisser tel quel), et les vitres du côté droit, toujours dessinées fermées et teintées dans le calque.

Retouche du 28/11, 15 h 30 (owner : « la rangée arrière, le dossier a l'air trop en avant ») : banquette arrière et ses trois appuie-tête reculés de 13 cm dans le modèle, l'appuie-tête arrive à la fin de l'ouverture, juste avant le montant. Les quatre calques `*_winin_*.png` ont été refaits, mêmes noms, mêmes places.

Retouche du 28/11, 15 h 45 (demande de owner, photos de sa voiture à l'appui) : la banquette arrière est reculée de 15 cm et son dossier et ses appuie-tête sont inclinés vers l'arrière (30 cm par mètre de hauteur). En profil, les appuie-tête arrière sont maintenant cachés derrière le montant ; en vue 3/4 on voit la banquette. Les quatre calques `*_winin_*.png` et l'aperçu sont remplacés, mêmes noms, mêmes tailles, mêmes positions.
