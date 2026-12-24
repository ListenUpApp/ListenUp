package com.calypsan.listenup.client.domain.readingorder

import com.calypsan.listenup.client.domain.model.Chapter

/*
 * Books to try the story finder on. Each chapter is its length in seconds and its name.
 */

internal fun chaptersOf(list: String): List<Chapter> {
    var start = 0L
    return list.trim().split(Regex("""\s*\|\s*|\n""")).mapIndexed { index, line ->
        val [seconds, title] = line.split(" ", limit = 2)
        val duration = seconds.toLong() * 1_000
        Chapter(id = "$index", title = title, duration = duration, startTime = start).also { start += duration }
    }
}

internal const val NINE_LANTERNS = """
290 Preface | 250 The Coastal Map | 10 The Glassblower's Debt | 220 Prologue | 1730 Night Two | 1290 Night Three
110 Night Five | 760 Night Twelve | 810 Night Seventeen | 1660 Night Thirty | 480 Night Forty-Two
420 Night Fifty-Eight | 400 Night Fifty-Nine | 490 Night Seventy | 1540 Night Seventy-Six | 200 Night Eighty-Five
340 Night Ninety-Seven | 2730 Night Ninety-Eight | 880 Epilogue | 230 Postscript | 2750 The Light at Carrow
150 Postscript | 260 The Northern Map | 2720 The Seventh Thread | 80 Postscript
2760 Captain Bram and the Caves of Osk, Episodes Fourteen Through Sixteen | 120 Postscript
20 Ashfall: The Untold Year | 10 Part One Harbour | 1900 1 | 880 2 | 10 Part Two Tide | 1880 1 | 400 2 | 1090 3
220 4 | 10 Part Three Smoke | 830 1 | 1430 2 | 730 3 | 10 Part Four Road | 120 1 | 510 2 | 420 3 | 670 4
10 Part Five Salt | 190 1 | 1140 2 | 1020 3 | 10 Part Six Home | 1120 1 | 700 2 | 300 3 | 980 4 | 610 5 | 280 6
620 7 | 970 8 | 240 9 | 290 Epilogue | 160 Postscript | 200 The Desert Map | 10 Black Dunes | 630 Prologue
2560 Chapter One | 150 Postscript | 210 The Woodland Map | 7620 Lanterns for Patience on the Roads of Night
150 Postscript | 150 The Island Map | 7220 Third of the Morning | 160 Postscript | 270 The Highland Map
10 Ropewalker | 1010 1 | 1000 2 | 900 3 | 760 4 | 200 5 | 1110 6 | 980 7 | 1660 8 | 830 9 | 960 10 | 430 11 | 520 12
770 13 | 1290 14 | 940 15 | 430 16 | 810 17 | 1320 18 | 1340 19 | 930 20 | 170 Postscript
"""

internal const val FOURTEEN_DOORS = """
60 Opening Credits | 3570 Waiting Room Nine | 3980 Mending the Patient Gate at the Orchard
2140 The Hidden Ladder and the Cellar | 4350 The Pale Garden and the Orchard | 3830 The Wooden Market
9770 The Amber Harbour and the Clock | 7090 The Orchard | 3370 L.B.’s Catalogue of Moths
3740 The Amber Gate and the Gate | 4390 The Gentle Ribbon and the Candle | 2640 The Amber Orchard and the Clock
5570 2209 | 5730 The Distant Market | 1940 Hidden Ladder | 60 End Credits
"""

internal const val PAPER_KITES = """
20 Opening Credits | 10 Part 1: 1950: Tall Men in Paper Hats
2920 Chapter I: A Ferry for the Clock. A Bridge for the Ladder. A Ribbon for the Gate. The Silver Ladder.
3600 Chapter II: A Feather for the Harbour. An Orchard for the Anchor. The Restless Wagon. A Market for the Needle. Finding the Ribbon. Burying the Ferry.
2370 Chapter III: The Northern Bridge. A Needle for the Compass. The Gentle Ferry.
3500 Chapter IV: A Quarry for the Saddle. Finding the Ferry. A Harbour for the Ladder. A Market for the Bridge.
2260 Chapter V: Mending the Kiln. Trading the Orchard. A Harbour for the Needle. A Ribbon for the Basket. Burying the Feather. Leaving the Well.
1910 Chapter VI: The Winter Quarry. A Wagon for the Harbour. The Velvet Feather. A Candle for the Saddle. A Cellar for the Lantern.
3000 Chapter VII: Burying the Bridge. A Ladder for the Quarry. The Crooked Needle. Mending the Chimney.
2650 Chapter VIII: The Patient Candle. Leaving the Bridge. Trading the Clock. Mending the Well. Following the Feather.
5710 Chapter IX: The Cellar
4310 Chapter X: A Saddle for the Candle. The Painted Harbour. The Painted Compass. A Compass for the Lantern.
2860 Chapter XI: Mending the Mirror. Counting the Kettle. Burying the Anchor. A Bell for the Kettle. A Tunnel for the Meadow. A Gate for the Wagon.
20 Part 2: 1956: Kites over Avalon | 150 Chapter 1 | 260 Chapter 2 | 340 Chapter 3 | 1060 Chapter 4 | 1060 Chapter 5
150 Chapter 6 | 890 Chapter 7 | 510 Chapter 8 | 230 Chapter 9 | 360 Chapter 10 | 410 Chapter 11 | 390 Chapter 12
540 Chapter 13 | 480 Chapter 14 | 150 Chapter 15 | 300 Chapter 16 | 350 Chapter 17 | 140 Chapter 18 | 950 Chapter 19
480 Chapter 20 | 1180 Chapter 21 | 280 Chapter 22 | 260 Chapter 23 | 960 Chapter 24 | 240 Chapter 25
270 Chapter 26 | 460 Chapter 27 | 1070 Chapter 28 | 470 Chapter 29 | 170 Chapter 30 | 130 Chapter 31
520 Chapter 32 | 850 Chapter 33 | 500 Chapter 34 | 470 Chapter 35 | 230 Chapter 36 | 180 Chapter 37 | 90 Chapter 38
1360 Chapter 39 | 700 Chapter 40 | 180 Chapter 41 | 580 Chapter 42 | 250 Chapter 43 | 530 Chapter 44
10 Part 3: 1973: Lucky Tom | 330 Chapter 1: 6:35 A.M. | 170 Chapter 2: 8:35 A.M. | 350 Chapter 3: 8:00 A.M.
1160 Chapter 4: 9:25 A.M. | 380 Chapter 5: 9:05 A.M. | 510 Chapter 6: 10:20 A.M. | 340 Chapter 7: 10:35 A.M.
1110 Chapter 8: 10:05 A.M. | 320 Chapter 9: 1:00 P.M. | 320 Chapter 10: 4:45 P.M. | 490 Chapter 11: 4:00 P.M.
210 Chapter 12: 5:35 P.M. | 1110 Chapter 13: 5:45 P.M. | 7030 Part 4: 1989: Why We Left the Island
2480 Part 5: 1989: The Last Bus Is Leaving
"""

internal const val THREE_SEXTONS = """
20 Opening Credits | 10 Dedication | 10 Counting Lighthouses | 230 1 | 360 2 | 630 3 | 540 4 | 1240 5 | 490 6
360 7 | 230 8 | 930 9 | 260 10 | 230 11 | 980 12 | 280 13 | 340 14 | 240 15 | 440 16 | 330 17 | 290 18 | 1090 19
490 20 | 10 Trading the Patient Candle at the Ladder | 350 1 | 260 2 | 320 3 | 340 4 | 70 5 | 380 6 | 310 7 | 300 8
110 9 | 300 10 | 670 11 | 290 12 | 260 13 | 190 14 | 370 15 | 310 16 | 140 17 | 200 18 | 100 19 | 340 20 | 280 21
460 22 | 280 23 | 340 24 | 440 25 | 500 26 | 200 27 | 120 28 | 260 29 | 200 30 | 210 31 | 90 32 | 240 33 | 210 34
140 35 | 60 36 | 100 37 | 60 38 | 60 39 | 140 40 | 130 41 | 120 42 | 100 43 | 160 44 | 60 45 | 60 46 | 120 47
10 The Narrow Garden | 220 1 | 170 2 | 330 3 | 190 4 | 560 5 | 260 6 | 280 7 | 260 8 | 210 9 | 350 10 | 630 11
1040 12 | 690 13 | 350 14 | 360 15 | 100 16 | 200 17 | 200 18 | 290 19 | 230 20 | 170 21 | 130 22 | 450 23 | 340 24
200 25 | 360 26 | 290 27 | 200 28 | 360 29 | 190 30 | 100 31 | 120 32 | 280 33 | 160 34 | 220 35 | 350 36 | 190 37
50 End Credits
"""

internal const val LOVECRAFT = """
920 Opening Credits | 1320 The Alchemist | 20 At the Mountains of Madness | 1260 Chapter I | 2240 Chapter II
1380 Chapter III | 1180 Chapter IV | 1630 Chapter V | 970 Chapter VI | 1290 Chapter VII | 1100 Chapter VIII
1440 Chapter IX | 990 Chapter X | 1270 Chapter XI | 780 Chapter XII | 210 Azathoth | 880 The Beast in the Cave
1620 Beyond the Wall of Sleep | 440 The Book | 50 The Call of Cthulhu | 1050 Chapter I: The Horror In Clay
1760 Chapter II: The Tale of Inspector Legrasse | 1570 Chapter III: The Madness from the Sea
50 The Case of Charles Dexter Ward | 10 I. A Result and a Prologue | 700 Chapter I | 740 Chapter II
10 II. An Antecedent and a Horror | 970 Chapter I | 670 Chapter II | 880 Chapter III | 810 Chapter IV
880 Chapter V | 350 Chapter VI | 10 III. A Search and an Evocation | 700 Chapter I | 520 Chapter II
490 Chapter III | 810 Chapter IV | 570 Chapter V | 670 Chapter VI | 10 IV. A Mutation and a Madness | 590 Chapter I
770 Chapter II | 920 Chapter III | 1140 Chapter IV | 10 V. A Nightmare and a Cataclysm | 480 Chapter I
590 Chapter II | 580 Chapter III | 1090 Chapter IV | 890 Chapter V | 690 Chapter VI | 900 Chapter VII
490 The Cats of Ulthar | 940 Celephaïs | 4380 The Colour out of Space | 1220 Cool Air | 790 Dagon
540 The Descendant | 1210 Discarded Draft of “The Shadow Over Innsmouth” | 1020 The Doom that Came to Sarnath
15780 The Dream-Quest of Unknown Kadath | 5300 The Dreams in the Witch House | 90 The Dunwich Horror | 510 Chapter I
520 Chapter II | 420 Chapter III | 470 Chapter IV | 580 Chapter V | 540 Chapter VI | 860 Chapter VII
720 Chapter VIII | 840 Chapter IX | 840 Chapter X | 640 The Evil Clergyman | 310 Ex Oblivione
20 Facts Concerning the Late Arthur Jermyn and His Family | 600 Chapter I | 710 Chapter II | 1340 The Festival
1170 From Beyond | 3500 The Haunter of the Dark | 1600 He | 20 Herbert West—Reanimator
740 Chapter I: From the Dark | 710 Chapter II: The Plague-Daemon | 700 Chapter III: Six Shots by Moonlight
700 Chapter IV: The Scream of the Dead | 750 Chapter V: The Horror from the Shadows
740 Chapter VI: The Tomb-Legions | 330 History of the Necronomicon | 40 The Horror at Red Hook | 340 Chapter I
410 Chapter II | 440 Chapter III | 570 Chapter IV | 280 Chapter V | 630 Chapter VI | 420 Chapter VII
1230 The Hound | 1120 Hypnos | 670 Ibid | 1170 In the Vault | 180 The Little Glass Bottle | 20 The Lurking Fear
760 Chapter I: The Shadow on the Chimney | 720 Chapter II: A Passer in the Storm
770 Chapter III: What the Red Glare Meant | 820 Chapter IV: The Horror in the Eyes | 180 Memory | 1180 The Moon-Bog
1270 The Music of Erich Zann | 20 The Mysterious Ship - Long Version | 30 Chapter 1 | 30 Chapter 2 | 20 Chapter 3
30 Chapter 4 | 30 Chapter 5 | 30 Chapter 6 | 30 Chapter 7 | 40 Chapter 8 | 30 Chapter 9 | 50 Chapter 10
20 The Mysterious Ship - Short Version | 30 Chapter 1 | 10 Chapter 2 | 20 Chapter 3 | 20 Chapter 4 | 20 Chapter 5
30 Chapter 6 | 20 Chapter 7 | 20 Chapter 8 | 40 Chapter 9 | 20 The Mystery of the Grave-Yard
60 Chapter I: The Burns’s Tomb | 40 Chapter II: Mysterious Mr. Bell | 30 Chapter III: At the Police Station
30 Chapter IV: The West Window | 40 Chapter V: The Secret of the Grave | 30 Chapter VI: The Chase for Bell
30 Chapter VII: The Hackman | 70 Chapter VIII: Bell's Surprise | 40 Chapter IX: The Trial
50 Chapter X: Dobson’s Story | 20 Chapter XI: The Mystery unveiled | 50 Chapter XII: Conclusion
1940 The Nameless City | 500 Nyarlathotep | 1070 Old Bugs | 780 The Other Gods | 960 The Outsider
2020 Pickman’s Model | 1260 The Picture in the House | 580 Polaris | 1030 The Quest of Iranon
2840 The Rats in the Walls | 730 A Reminiscence of Dr. Samuel Johnson | 220 The Secret Cave
20 The Shadow out of Time | 1080 Chapter I | 1090 Chapter II | 1190 Chapter III | 1670 Chapter IV | 1010 Chapter V
1320 Chapter VI | 890 Chapter VII | 1390 Chapter VIII | 20 The Shadow Over Innsmouth | 1350 Chapter I
1880 Chapter II | 2070 Chapter III | 2890 Chapter IV | 960 Chapter V | 20 The Shunned House | 580 Chapter I
770 Chapter II | 870 Chapter III | 920 Chapter IV | 790 Chapter V | 1910 The Silver Key
990 The Statement of Randolph Carter | 1470 The Strange High House in the Mist | 820 The Street
1040 Sweet Ermengarde | 1940 The Temple | 450 The Terrible Old Man | 20 The Thing on the Doorstep | 500 Chapter I
480 Chapter II | 450 Chapter III | 810 Chapter IV | 610 Chapter V | 400 Chapter VI | 620 Chapter VII
20 Through the Gates of the Silver Key | 910 Chapter 1 | 250 Chapter 2 | 1140 Chapter 3 | 570 Chapter 4
890 Chapter 5 | 640 Chapter 6 | 440 Chapter 7 | 690 Chapter 8 | 1570 The Tomb | 1050 The Transition of Juan Romero
630 The Tree | 20 Under the Pyramids | 1830 Chapter 1 | 2110 Chapter 2 | 1140 The Unnamable | 1000 The Very Old Folk
300 What the Moon Brings | 20 The Whisperer in Darkness | 880 Chapter 1 | 1490 Chapter 2 | 930 Chapter 3
960 Chapter 4 | 1000 Chapter 5 | 1110 Chapter 6 | 1660 Chapter 7 | 1320 Chapter 8 | 960 The White Ship
490 The Life and Times of H. P. Lovecraft
"""

internal const val THE_TENANT = """
40 Opening Credits | 160 Preface | 10 Tenant | 1210 Chapter One | 260 Chapter Two | 980 Chapter Three
660 Chapter Four | 970 Chapter Five | 1490 Chapter Six | 1540 Chapter Seven | 540 Chapter Eight
10 Tenant: Paper Walls | 10 Part One | 1020 Chapter One | 750 Chapter Two | 290 Chapter Three | 300 Chapter Four
530 Chapter Five | 580 Chapter Six | 390 Chapter Seven | 10 Part Two | 1400 Chapter Eight | 890 Chapter Nine
360 Chapter Ten | 440 Chapter Eleven | 1350 Chapter Twelve | 1770 Chapter Thirteen | 810 Chapter Fourteen
330 Chapter Fifteen | 10 Part Three | 1030 Chapter Sixteen | 670 Chapter Seventeen | 530 Chapter Eighteen
850 Chapter Nineteen | 470 Chapter Twenty | 580 Chapter Twenty-One | 420 Epilogue | 10 The Landlord's Eye
1400 Chapter One | 1030 Chapter Two | 900 Chapter Three | 620 Chapter Four | 1240 Chapter Five | 550 Chapter Six
730 Chapter Seven | 930 Chapter Eight | 910 Chapter Nine | 340 Chapter Ten | 1080 Chapter Eleven
750 Chapter Twelve | 750 Chapter Thirteen | 1270 Chapter Fourteen | 430 Epilogue | 190 Acknowledgements
30 End Credits
"""

internal const val WELLS = """
40 Opening Credits | 780 Introduction - A. N. Editor | 60 The War of the Worlds
10 Book 1: The Coming of the Martians | 850 Chapter 1: The Eve of the War | 470 Chapter 2: The Falling Star
340 Chapter 3: On Horsell Common | 420 Chapter 4: The Cylinder Opens | 540 Chapter 5: The Heat-Ray
290 Chapter 6: The Heat-Ray in the Chobham Road | 470 Chapter 7: How I Reached Home | 360 Chapter 8: Friday Night
680 Chapter 9: The Fighting Begins | 800 Chapter 10: In the Storm | 720 Chapter 11: At the Window
1360 Chapter 12: What I Saw of the Destruction of Weybridge and Shepperton
660 Chapter 13: How I Fell in with the Curate | 1340 Chapter 14: In London
1080 Chapter 15: What Had Happened in Surrey | 1540 Chapter 16: The Exodus from London
1220 Chapter 17: The Thunder Child | 10 Book 2: The Earth Under the Martians | 950 Chapter 1: Under Foot
1260 Chapter 2: What We Saw from the Ruined House | 730 Chapter 3: The Days of Imprisonment
600 Chapter 4: The Death of the Curate | 370 Chapter 5: The Stillness | 460 Chapter 6: The Work of Fifteen Days
2010 Chapter 7: The Man on Putney Hill | 1220 Chapter 8: Dead London | 710 Chapter 9: Wreckage
520 Chapter 10: The Epilogue | 40 The First Men in the Moon | 2160 Chapter 1: Mr. Bedford Meets Mr. Cavor at Lympne
1040 Chapter 2: The First Making of Cavorite | 1000 Chapter 3: The Building of the Sphere
500 Chapter 4: Inside the Sphere | 750 Chapter 5: The Journey to the Moon | 530 Chapter 6: The Landing on the Moon
700 Chapter 7: Sunrise on the Moon | 540 Chapter 8: A Lunar Morning | 1200 Chapter 9: Prospecting Begins
750 Chapter 10: Lost Men in the Moon | 1380 Chapter 11: The Mooncalf Pastures | 540 Chapter 12: The Selenite's Face
910 Chapter 13: Mr. Cavor Makes Some Suggestions | 690 Chapter 14: Experiments in Intercourse
1340 Chapter 15: The Giddy Bridge | 950 Chapter 16: Points of View
1240 Chapter 17: The Fight in the Cave of the Moon Butchers | 1130 Chapter 18: In the Sunlight
1450 Chapter 19: Mr. Bedford Alone | 890 Chapter 20: Mr. Bedford in Infinite Space
1730 Chapter 21: Mr. Bedford at Littlestone | 460 Chapter 22: The Astonishing Communication of Mr. Julius Wendigee
1030 Chapter 23: An Abstract of the Six Messages First Received from Mr. Cavor
2390 Chapter 24: The Natural History of the Selenites | 2190 Chapter 25: The Grand Lunar
240 Chapter 26: The Last Message Cavor Sent to the Earth | 40 The Time Machine | 1170 Chapter 1 | 760 Chapter 2
820 Chapter 3 | 1490 Chapter 4 | 2450 Chapter 5 | 770 Chapter 6 | 960 Chapter 7 | 890 Chapter 8 | 930 Chapter 9
410 Chapter 10 | 750 Chapter 11 | 690 Chapter 12 | 120 Epilogue | 40 The Invisible Man: A Grotesque Romance
780 Chapter 1: The Strange Man's Arrival | 710 Chapter 2: Mr. Teddy Henfrey's First Impressions
730 Chapter 3: The Thousand and One Bottles | 930 Chapter 4: Mr. Cuss Interviews the Stranger
300 Chapter 5: The Burglary at the Vicarage | 540 Chapter 6: The Furniture that Went Mad
1160 Chapter 7: The Unveiling of the Stranger | 70 Chapter 8: In Transit | 840 Chapter 9: Mr. Thomas Marvel
380 Chapter 10: Mr. Marvel's Visit to Iping | 450 Chapter 11: In the Coach and Horses
670 Chapter 12: The Invisible Man Loses His Temper | 300 Chapter 13: Mr. Marvel Discusses His Resignation
780 Chapter 14: At Port Stowe | 250 Chapter 15: The Man Who Was Running | 490 Chapter 16: In The Jolly Cricketers
1060 Chapter 17: Dr. Kemp's Visitor | 530 Chapter 18: The Invisible Man Sleeps
750 Chapter 19: Certain First Principles | 1360 Chapter 20: At The House in Great Portland Street
690 Chapter 21: In Oxford Street | 820 Chapter 22: In The Emporium | 1300 Chapter 23: In Drury Lane
540 Chapter 24: The Plan That Failed | 250 Chapter 25: The Hunting of the Invisible Man
580 Chapter 26: The Wicksteed Murder | 1130 Chapter 27: The Siege of Kemp's House
810 Chapter 28: The Hunter Hunted | 260 The Epilogue | 40 The Island of Doctor Moreau | 170 Introduction
340 Chapter 1: In the Dingey of the Lady Vain | 360 Chapter 2: The Man Who was Going Nowhere
640 Chapter 3: The Strange Face | 410 Chapter 4: At the Schooner's Rail
470 Chapter 5: The Man Who Had Nowhere to Go | 610 Chapter 6: The Evil-Looking Boatmen
600 Chapter 7: The Locked Door | 370 Chapter 8: The Crying of the Puma | 1170 Chapter 9: The Thing in the Forest
420 Chapter 10: The Crying of the Man | 640 Chapter 11: The Hunting of the Man
1040 Chapter 12: The Sayers of the Law | 570 Chapter 13: A Parley | 1390 Chapter 14: Doctor Moreau Explains
640 Chapter 15: Concerning the Beast Folk | 1440 Chapter 16: How the Beast Folk Taste Blood
570 Chapter 17: A Catastrophe | 490 Chapter 18: The Finding of Moreau | 880 Chapter 19: Montgomery's Bank Holiday
600 Chapter 20: Alone with the Beast Folk | 1410 Chapter 21: The Reversion of the Beast Folk
400 Chapter 22: The Man Alone | 70 End Credits
"""

internal const val HARBOUR_TALES = """
10 Opening Credits | 10 Note to Listener | 10 Dedication | 540 Preface | 5540 "Mending the Ladder" by Ines Lowe
5860 "The Hollow Lantern" by Rosa Fenn | 1160 "A Ladder for the Cellar" by Rosa Marsh
4370 "The Crooked Anchor" by Paul Fenn | 740 "A Mirror for the Cellar" by Rosa Holt
10 "Leaving the Ladder" by Paul Birch | 4860 I: Finding the Distant Harbour at the Kettle | 2690 II: The Velvet Bell
4390 III: A Mirror for the Quarry | 3350 IV: Mending Meadows | 4620 V: The Crooked Meadow and the Cellar
140 Epilogue | 30 End Credits
"""

internal const val MILLERS_FABLES = """
40 Opening Credits | 410 Introduction | 430 The Midnight Clock and the Kiln
440 The Miller on The Midnight Clock and the Kiln | 650 The Weathered Meadow and the Ferry
370 The Miller on The Weathered Meadow and the Ferry | 480 A Tunnel for the Harbour
430 The Miller on A Tunnel for the Harbour | 750 Burying the Borrowed Cellar at the Needle
470 The Miller on Burying the Borrowed Cellar at the Needle | 340 The Hidden Clock and the Needle
730 The Miller on The Hidden Clock and the Needle | 210 End Credits
"""

internal const val THREE_CHAPTERS = """
3750 Chapter 1 | 4120 Chapter 2 | 4590 Chapter 3
"""

internal const val THIRTEEN_CHAPTERS = """
4270 Chapter 1 | 740 Chapter 2 | 4360 Chapter 3 | 570 Chapter 4 | 5100 Chapter 5 | 620 Chapter 6 | 5280 Chapter 7
840 Chapter 8 | 5850 Chapter 9 | 870 Chapter 10 | 3770 Chapter 11 | 3550 Chapter 12 | 1230 Chapter 13
"""

internal const val FORTY_THREE_CHAPTERS = """
840 Chapter 1 | 910 Chapter 2 | 980 Chapter 3 | 1040 Chapter 4 | 1010 Chapter 5 | 890 Chapter 6 | 1010 Chapter 7
1070 Chapter 8 | 940 Chapter 9 | 760 Chapter 10 | 830 Chapter 11 | 790 Chapter 12 | 790 Chapter 13 | 800 Chapter 14
780 Chapter 15 | 860 Chapter 16 | 840 Chapter 17 | 740 Chapter 18 | 480 Chapter 19 | 600 Chapter 20 | 800 Chapter 21
280 Chapter 22 | 170 Chapter 23 | 210 Chapter 24 | 330 Chapter 25 | 200 Chapter 26 | 400 Chapter 27 | 130 Chapter 28
60 Chapter 29 | 120 Chapter 30 | 70 Chapter 31 | 80 Chapter 32 | 290 Chapter 33 | 460 Chapter 34 | 310 Chapter 35
950 Chapter 36 | 1030 Chapter 37 | 1000 Chapter 38 | 990 Chapter 39 | 750 Chapter 40 | 760 Chapter 41
720 Chapter 42 | 720 Chapter 43
"""

internal const val THE_SALT_ROAD = """
10 Opening Credits | 20 Dedication | 2160 Prologue | 40 Part One : A Bell for the Gate | 1290 Chapter 1
2320 Chapter 2 | 2630 Chapter 3 | 3280 Chapter 4 | 2730 Chapter 5 | 3510 Chapter 6 | 2600 Chapter 7 | 3100 Chapter 8
10 Part Two : The Stubborn Basket and the Basket | 1910 Chapter 9 | 2700 Chapter 10 | 1290 Chapter 11
2660 Chapter 12 | 1750 Chapter 13 | 1620 Chapter 14 | 710 Chapter 15
60 Part Three : The Northern Compass and the Well | 1510 Chapter 16 | 1770 Chapter 17 | 3210 Chapter 18
2170 Chapter 19 | 2310 Chapter 20 | 3030 Chapter 21 | 1970 Chapter 22 | 2600 Chapter 23 | 1950 Chapter 24
1980 Chapter 25 | 10 Part Four : Watching the Crooked Meadow at the Quarry | 1850 Chapter 26 | 2200 Chapter 27
2960 Chapter 28 | 2450 Chapter 29 | 2460 Chapter 30 | 2650 Chapter 31 | 2160 Chapter 32 | 1820 Chapter 33
1690 Chapter 34 | 20 Part Five : Counting the Copper Basket at the Mirror | 1730 Chapter 35 | 2540 Chapter 36
1770 Chapter 37 | 1990 Chapter 38 | 1540 Epilogue
"""

internal const val THE_LONG_WINTER = """
60 Opening Credits | 10 Dedication | 630 Prelude to the Long Winter | 2530 Prologue: The Mirror
10 Part One: Midnight Anchor | 1910 1: Cellars | 2200 2: A Cellar for the Cellar | 2170 3: The Amber Ladder
1870 4: The Restless Garden | 1730 5: Bell | 3030 6: The Anchor | 2650 7: Counting Quarries
2950 8: A Cellar for the Basket | 1070 9: Gate | 1000 10: A Ladder for the Kiln | 1430 11: Candle | 10 Interludes
880 I-1: Quarry | 580 I-2: The Basket | 870 I-3: A Bell for the Harbour | 10 Part Two: A Candle for the Lighthouse
3330 12: Chimney | 1470 13: Painted Lantern | 1700 14: Kettles | 3970 15: Mending Anchors | 2280 16: Wells
2890 17: A Kiln for the Cellar | 3600 18: The Hidden Clock | 2530 19: Kettle | 350 20: Lantern
1850 21: A Chimney for the Kiln | 2370 22: The Wooden Tunnel | 2290 23: Crooked Lantern
1460 24: Watching the Ferry | 1340 25: Watching Needles | 2690 26: Ribbons | 3680 27: The Clock | 4050 28: Market
10 Interludes | 1200 I-4: Orchards | 890 I-5: Trading the Well | 1480 I-6: A Kettle for the Clock
10 Part Three: Tunnels | 2880 29: Needle | 1520 30: Counting Needles | 850 31: The Borrowed Kettle
1840 32: Leaving Clocks | 2440 33: Wagons | 890 34: Basket | 800 35: The Amber Garden and the Mirror
2380 36: Weathered Ladder | 2450 37: Meadows | 810 38: Clock | 1580 39: The Forgotten Bell
2200 40: The Midnight Mirror and the Lighthouse | 910 41: A Clock for the Basket | 2390 42: Watching the Feather
2100 43: Following Kilns | 2100 44: Watching Wells | 3320 45: Lighthouse | 3160 46: Leaving the Candle
2010 47: Lighthouses | 1460 48: Harbour | 1460 49: The Harbour | 540 50: Tidal Ferry | 840 51: Weathered Kettle
10 Interludes | 540 I-7: Feathers | 630 I-8: Saddle | 1130 I-9: Watching the Chimney | 10 Part Four: Patient Saddle
2940 52: Mending the Tidal Well at the Compass | 1050 53: Bridges | 2430 54: Bells | 2530 55: The Silver Bell
1920 56: The Velvet Cellar | 4030 57: Lanterns | 3200 58: Finding Lighthouses | 2720 59: Counting Candles
1900 60: Following the Pale Harbour at the Ladder | 1420 61: The Hollow Harbour | 2100 62: Weathered Bridge
920 63: Mirror | 1370 64: Following the Candle | 1580 65: Hidden Kiln | 1030 66: Harbours | 3220 67: Orchard
2740 68: Baskets | 3380 69: Tunnel | 20 Part Five: Counting the Bell | 1010 70: A Market for the Kiln
1250 71: Mending the Orchard | 380 72: Meadow | 1510 73: Ladder | 410 74: Bridge | 940 75: Following the Meadow
770 Epilogue: The Distant Lighthouse | 100 Endnote | 650 Tables of Weather | 50 End Credits
"""

internal const val THE_CARD_TABLE = """
260 Opening Credits | 10 PROLOGUE THE MILLER | 820 PROLOGUE | 10 MENDING MIRRORS | 1860 CHAPTER 1 Winter Orchard
2200 CHAPTER 2 Copper Chimney | 3420 CHAPTER 3 A Clock for the Garden | 4720 CHAPTER 4 Finding Compasses
4360 CHAPTER 5 Leaving the Wagon | 2770 DEAL | 10 A MARKET FOR THE WAGON | 3190 CHAPTER 1 Trading the Meadow
1510 CHAPTER 2 Watching the Compass | 2610 CHAPTER 3 Watching the Midnight Chimney at the Gate
3850 CHAPTER 4 The Patient Cellar and the Orchard | 4040 REDEAL | 10 COPPER HARBOUR
1520 CHAPTER 1 Following Markets | 1420 CHAPTER 2 Quiet Harbour | 3970 CHAPTER 3 A Well for the Candle
2420 CHAPTER 4 Following Anchors | 900 FINAL DEAL | 1940 AFTERWORD
"""

internal const val THE_STORM_CELLAR = """
160 Opening Credits | 30 Foreword | 10 Hailstone | 320 Chapter 1 | 250 Chapter 2 | 120 Chapter 3 | 240 Chapter 4
150 Chapter 5 | 300 Chapter 6 | 170 Chapter 7 | 130 Chapter 8 | 60 Chapter 9 | 90 Chapter 10 | 220 Chapter 11
180 Chapter 12 | 280 Chapter 13 | 90 Chapter 14 | 200 Chapter 15 | 140 Chapter 16 | 270 Chapter 17
8540 The Salt-Wife (Part 1) | 18760 The Rain Under the Door | 3790 The Salt-Wife (Part 2) | 10 Midnight Ferry
210 Chapter 1 | 180 Chapter 2 | 50 Chapter 3 | 80 Afterword | 2580 End Credits
"""

internal const val THE_IRON_COURT = """
40 Opening Credits | 460 The Finish | 10 PART I | 430 Forgotten Bridge | 2790 Mirrors | 1030 Burying the Compass
2110 The Distant Garden | 500 Mending the Lantern | 1180 Trading the Narrow Quarry at the Mirror
2090 Watching Compasses | 2060 A Needle for the Lantern | 1890 The Winter Well | 1960 The Painted Candle
1520 An Orchard for the Candle | 2990 The Distant Ferry and the Gate | 2580 The Narrow Ribbon and the Meadow
1680 The Tidal Saddle and the Feather | 1420 Needles | 1370 Mending the Distant Chimney at the Anchor
900 A Kettle for the Orchard | 3090 A Saddle for the Meadow | 30 PART II | 1890 A Market for the Chimney
1850 A Basket for the Meadow | 920 The Pale Needle | 1260 Counting Wells | 1420 A Wagon for the Feather
1700 A Compass for the Harbour | 760 Ladders | 1080 Counting the Gate | 1650 Rusted Clock | 1810 Mirrors
2920 Wagon | 1590 Forgotten Basket | 2390 The Velvet Kiln | 1290 The Tidal Meadow and the Harbour
1220 A Chimney for the Quarry | 900 Leaving the Winter Compass at the Chimney | 1610 Amber Chimney
2690 Finding the Patient Harbour at the Quarry | 2930 A Ferry for the Needle | 3120 The Stubborn Gate and the Gate
1900 Narrow Anchor | 1800 The Broken Mirror | 930 Mending Lanterns | 1590 Counting the Quarry | 1290 Feather
3970 Finding Ferries | 1500 A Meadow for the Ferry
"""

internal const val NINE_HEIRS = """
4270 Prologue | 1010 Maren | 1960 Odile | 2400 Tobin | 1510 Wren | 1600 Maren | 2000 Piet | 2130 Halda | 2050 Tobin
1280 Maren | 2860 Corin | 3510 Joss | 2430 Sabela | 1030 Piet | 2390 Maren | 2140 Tobin | 2610 Wren | 2610 Tobin
1410 Odile | 2510 Maren | 2150 Tobin | 1480 Wren | 2830 Halda | 3300 Piet | 2620 Joss | 2260 Tobin | 1140 Maren
1530 Sabela | 1450 Wren | 1450 Tobin | 2110 Maren | 2150 Halda | 1320 Odile | 1570 Halda | 1540 Piet | 1140 Wren
1270 Tobin | 1230 Joss | 1340 Maren | 2360 Halda | 1690 Sabela | 2220 Tobin | 2800 Corin | 1250 Piet | 2120 Tobin
1820 Halda | 1560 Wren | 2920 Maren | 1840 Sabela | 1470 Tobin | 2190 Joss | 1920 Piet | 1610 Odile | 1320 Piet
1330 Tobin | 2410 Halda | 1500 Joss | 1080 Odile | 2570 Corin | 950 Tobin | 1000 Odile | 1240 Tobin | 1210 Odile
2110 Sabela | 2700 Maren | 1580 Odile | 2010 Joss | 1660 Tobin | 1870 Piet | 2070 Wren
"""
