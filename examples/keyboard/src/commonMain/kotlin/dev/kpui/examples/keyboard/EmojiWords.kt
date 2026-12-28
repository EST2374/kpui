package dev.kpui.examples.keyboard

/**
 * The emoji a word stands for, offered beside the words once it is typed: "Pizza" and its
 * slice. Written for the keyboard: the names of Unicode CLDR that the search goes by are those
 * of pictures ("Weinglas", "Konfettibombe") and miss what people write ("Wein", "Party",
 * "danke"), and its search words fit too much ("Gesicht" is a hundred faces).
 *
 * Only words that call for a picture by themselves. Left out are those that are mostly something
 * else ("Bank", "Schloss", "fly") or begin many other words ("Ei", "gut"), where the emoji would
 * take the place of a word that is needed, and those of illness and death, where a picture
 * offered by itself would hurt.
 */
internal object EmojiWords {
    /** The emoji [word] stands for in [language], as `EmojiList.find` knows it, or `null`. */
    fun of(word: String, language: KeyboardLanguage): String? = all(language)[word.lowercase()]

    /** Every word of [language], in small letters, with its emoji. */
    fun all(language: KeyboardLanguage): Map<String, String> = when (language) {
        KeyboardLanguage.German -> german
        KeyboardLanguage.English -> english
    }

    // Read when the first word ends, not with the keyboard.
    private val german by lazy {
        read(
            """
            ❤️ liebe herz herzen
            😘 kuss küsse küsschen bussi bussis
            🤗 umarmung umarme
            😂 haha hahaha hahahaha lol lustig
            😅 ups
            😊 freue lächeln
            😍 verliebt
            😢 traurig schade
            😭 weinen heulen
            😡 wütend sauer
            😴 müde schlafen
            😱 schock schockiert
            🙄 nervig
            😎 cool
            🤔 hmm überlege
            🙏 danke dankeschön bitte
            👍 super passt okay
            👋 hallo servus tschüss tschau ciao moin
            👏 bravo applaus
            💪 stark
            🤞 daumen
            🤝 abgemacht
            🎂 geburtstag geburtstagskuchen
            🎉 party feiern glückwunsch glückwünsche gratuliere gratulation
            🎁 geschenk geschenke
            🎈 luftballon luftballons
            🎄 weihnachten weihnachtsbaum christbaum
            🎅 weihnachtsmann nikolaus
            🎆 silvester feuerwerk
            🎃 halloween
            🐣 ostern
            🍀 glück
            👶 baby babys
            👪 familie
            👑 könig königin krone
            👻 gespenst geist
            🤖 roboter
            👽 alien aliens
            🐶 hund hunde hündchen
            🐱 katze katzen kater kätzchen
            🐭 maus mäuse
            🐰 hase hasen kaninchen osterhase
            🦊 fuchs
            🐻 bär bären
            🐼 panda
            🐯 tiger
            🦁 löwe löwen
            🐮 kuh kühe
            🐷 schwein schweine
            🐸 frosch frösche
            🐵 affe affen
            🐔 huhn hühner
            🐧 pinguin pinguine
            🐦 vogel vögel
            🦉 eule eulen
            🐴 pferd pferde
            🦄 einhorn einhörner
            🐝 biene bienen
            🦋 schmetterling schmetterlinge
            🐌 schnecke schnecken
            🕷️ spinne spinnen
            🐢 schildkröte schildkröten
            🐍 schlange schlangen
            🐙 oktopus
            🐟 fisch fische
            🐬 delfin delfine
            🦈 hai haie
            🐘 elefant elefanten
            🦒 giraffe giraffen
            🦔 igel
            🐑 schaf schafe
            🦆 ente enten
            🌹 rose rosen
            🌷 tulpe tulpen
            🌻 sonnenblume sonnenblumen
            🌸 blume blumen blüte blüten
            💐 blumenstrauß
            🌳 baum bäume
            🌵 kaktus
            🌴 palme palmen
            🍄 pilz pilze
            🍎 apfel äpfel
            🍐 birne birnen
            🍌 banane bananen
            🍊 orange orangen mandarine mandarinen
            🍋 zitrone zitronen
            🍓 erdbeere erdbeeren
            🍒 kirsche kirschen
            🍇 trauben weintrauben
            🍉 wassermelone melone
            🍍 ananas
            🥝 kiwi
            🍑 pfirsich pfirsiche marille marillen
            🥑 avocado avocados
            🍅 tomate tomaten paradeiser
            🥔 kartoffel kartoffeln erdäpfel
            🥕 karotte karotten möhre möhren
            🥒 gurke gurken
            🌽 mais kukuruz
            🥦 brokkoli
            🧅 zwiebel zwiebeln
            🧄 knoblauch
            🍞 brot
            🥐 croissant croissants kipferl
            🥨 brezel brezeln breze
            🧀 käse
            🥓 speck
            🍳 spiegelei frühstück
            🥞 pfannkuchen palatschinken
            🍔 burger hamburger
            🍟 pommes
            🍕 pizza pizzen
            🥙 döner kebab
            🌮 taco tacos
            🥗 salat
            🍝 pasta nudeln spaghetti
            🍣 sushi
            🍚 reis
            🍜 suppe ramen
            🍿 popcorn kino
            🍦 eis softeis
            🍩 donut donuts
            🍪 keks kekse
            🍰 kuchen torte
            🍫 schokolade schoki
            🍯 honig
            ☕ kaffee
            🍵 tee
            🍺 bier
            🍻 prost
            🍷 wein
            🥂 sekt anstoßen
            🍹 cocktail cocktails
            🥛 milch
            🧃 saft
            🍽️ essen abendessen mittagessen hunger
            🏠 zuhause daheim haus
            🏫 schule
            ⛪ kirche
            🏕️ camping zelten
            🏖️ strand
            ⛰️ berg berge
            🚗 auto
            🚕 taxi
            🚌 bus
            🚆 zug
            🚋 bim straßenbahn
            🚲 fahrrad rad
            🏍️ motorrad
            🚜 traktor
            ✈️ flugzeug flug flughafen
            🚀 rakete
            🚢 schiff
            🧳 koffer
            🌴 urlaub
            ⏰ wecker
            ☀️ sonne sonnig
            🌙 mond
            ⭐ stern
            ✨ sterne
            ☁️ wolke wolken
            🌧️ regen regnet
            ⛈️ gewitter
            ❄️ schnee schneit
            ⛄ schneemann
            🥶 kalt eiskalt
            🥵 heiß hitze
            🌈 regenbogen
            🔥 feuer
            💧 wasser
            🌊 meer welle wellen
            ⚽ fußball
            🏀 basketball
            🎾 tennis
            🏐 volleyball
            🏓 tischtennis
            ⛷️ skifahren schifahren
            🏊 schwimmen
            🏃 joggen
            🚴 radfahren
            🏆 pokal
            🥇 gewonnen
            🎮 zocken gaming
            🎲 brettspiel spieleabend
            🎨 malen kunst
            🎵 musik lied song
            🎸 gitarre
            🎹 klavier
            🥁 schlagzeug
            🎤 singen karaoke
            🎧 kopfhörer
            🎬 film filme
            📺 fernseher serie
            📷 foto fotos kamera
            📱 handy
            💻 laptop
            🔋 akku
            📚 bücher lernen
            📖 buch lesen
            ✏️ bleistift
            📅 termin kalender
            📦 paket
            ✉️ brief
            📞 anrufen
            💰 geld
            💡 idee
            🔑 schlüssel
            🛒 einkaufen supermarkt
            🛁 baden badewanne
            🚿 duschen dusche
            🛏️ bett
            👓 brille
            👗 kleid
            👟 schuhe
            👑 prinzessin
            💍 ring verlobt
            💎 diamant
            💄 lippenstift
            💩 kacke
            ✅ erledigt fertig
            🇦🇹 österreich
            🇩🇪 deutschland
            🇨🇭 schweiz
            🇮🇹 italien
            🇭🇷 kroatien
            🇬🇷 griechenland
            🇪🇸 spanien
            🇫🇷 frankreich
            """,
        )
    }

    private val english by lazy {
        read(
            """
            ❤️ love heart hearts
            😘 kiss kisses
            🤗 hug hugs
            😂 haha hahaha hahahaha lol lmao funny
            😅 oops
            😊 glad smile
            😍 gorgeous
            😢 sad
            😭 crying
            😡 angry furious
            😴 tired sleepy sleep
            😱 shocked omg
            🙄 annoying
            😎 cool
            🤔 hmm
            🙏 thanks please
            👍 okay great
            👋 hello bye goodbye
            👏 bravo
            💪 strong strength
            🎂 birthday
            🎉 party congratulations congrats celebrate
            🎁 gift gifts
            🎈 balloon balloons
            🎄 christmas
            🎅 santa
            🎆 fireworks
            🎃 halloween pumpkin
            🐣 easter
            🍀 luck lucky
            👶 baby babies
            👪 family
            👑 king queen crown princess
            👻 ghost ghosts
            🤖 robot robots
            👽 alien aliens
            🐶 dog dogs puppy
            🐱 cat cats kitten
            🐭 mouse mice
            🐰 rabbit bunny
            🦊 fox
            🐻 bear bears
            🐼 panda
            🐯 tiger
            🦁 lion lions
            🐮 cow cows
            🐷 pig pigs
            🐸 frog frogs
            🐵 monkey monkeys
            🐔 chicken chickens
            🐧 penguin penguins
            🐦 bird birds
            🦉 owl owls
            🐴 horse horses
            🦄 unicorn unicorns
            🐝 bee bees
            🦋 butterfly butterflies
            🐌 snail snails
            🕷️ spider spiders
            🐢 turtle turtles
            🐍 snake snakes
            🐙 octopus
            🐟 fish
            🐬 dolphin dolphins
            🦈 shark sharks
            🐘 elephant elephants
            🦒 giraffe giraffes
            🦔 hedgehog
            🐑 sheep
            🦆 duck ducks
            🌹 rose roses
            🌷 tulip tulips
            🌻 sunflower sunflowers
            🌸 flower flowers
            💐 bouquet
            🌳 tree trees
            🌵 cactus
            🍄 mushroom mushrooms
            🍎 apple apples
            🍐 pear pears
            🍌 banana bananas
            🍊 orange oranges
            🍋 lemon lemons
            🍓 strawberry strawberries
            🍒 cherry cherries
            🍇 grapes
            🍉 watermelon
            🍍 pineapple
            🥝 kiwi
            🍑 peach peaches
            🥑 avocado avocados
            🍅 tomato tomatoes
            🥔 potato potatoes
            🥕 carrot carrots
            🥒 cucumber
            🌽 corn
            🥦 broccoli
            🧅 onion onions
            🧄 garlic
            🍞 bread
            🥐 croissant croissants
            🥨 pretzel pretzels
            🧀 cheese
            🥓 bacon
            🍳 breakfast
            🥞 pancake pancakes
            🍔 burger burgers hamburger
            🍟 fries
            🍕 pizza pizzas
            🌮 taco tacos
            🥪 sandwich sandwiches
            🥗 salad
            🍝 pasta spaghetti noodles
            🍣 sushi
            🍚 rice
            🍜 soup ramen
            🍿 popcorn
            🍩 donut donuts doughnut
            🍪 cookie cookies
            🍰 cake
            🍫 chocolate
            🍯 honey
            ☕ coffee
            🍵 tea
            🍺 beer
            🍻 beers cheers
            🍷 wine
            🥂 champagne
            🍹 cocktail cocktails
            🥛 milk
            🧃 juice
            🍽️ dinner lunch hungry
            🏠 home house
            🏫 school
            ⛪ church
            🏕️ camping
            🏖️ beach
            ⛰️ mountain mountains
            🚗 car
            🚕 taxi cab
            🚌 bus
            🚆 train
            🚲 bike bicycle
            🏍️ motorcycle
            🚜 tractor
            ✈️ plane airplane flight airport
            🚀 rocket
            🚢 ship
            🧳 suitcase luggage
            🌴 vacation holiday holidays
            ⏰ alarm
            ☀️ sun sunny sunshine
            🌙 moon
            ⭐ star
            ✨ stars
            ☁️ cloud clouds cloudy
            🌧️ rain raining rainy
            ⛈️ thunderstorm
            ❄️ snow snowing
            ⛄ snowman
            🥶 freezing
            🌈 rainbow
            🔥 fire
            💧 water
            🌊 ocean waves
            ⚽ soccer football
            🏀 basketball
            🎾 tennis
            🏐 volleyball
            ⛷️ skiing
            🏊 swimming
            🚴 cycling
            🏆 trophy
            🎮 gaming
            🎨 painting
            🎵 music song
            🎸 guitar
            🎹 piano
            🥁 drums
            🎤 singing karaoke
            🎧 headphones
            🎬 movie movies
            📺 television
            📷 photo photos camera
            📱 phone
            💻 laptop
            🔋 battery
            📚 books studying
            📖 book reading
            📅 calendar appointment
            📦 package parcel
            ✉️ letter
            💰 money
            💡 idea
            🔑 key keys
            🛒 shopping groceries
            🛁 bath
            🚿 shower
            🛏️ bed
            👓 glasses
            👗 dress
            👟 shoes sneakers
            💍 ring engaged
            💎 diamond
            💄 lipstick
            💩 poop
            ✅ done
            """,
        )
    }

    private fun read(lines: String): Map<String, String> {
        val words = HashMap<String, String>()
        for (line in lines.lineSequence()) {
            val parts = line.trim().split(' ')
            for (i in 1 until parts.size) words[parts[i]] = parts[0]
        }
        return words
    }
}
