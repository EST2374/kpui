package dev.kpui.examples.keyboard

/**
 * What usually follows a word in a message, the likeliest first: "guten" and "Morgen", "wie" and
 * "geht's". Offered until the user's own words are known ([NextWords]), which come before these.
 * Written for the keyboard, not taken from a text of anyone's.
 */
object UsualNext {
    /** The words that usually follow [word] in [language], none where that is not known. */
    fun after(word: String, language: KeyboardLanguage): List<String> = of(language)[word.lowercase()].orEmpty()

    /** Those of them that begin with [prefix], in any case. */
    fun completions(word: String, prefix: String, language: KeyboardLanguage): List<String> =
        after(word, language).filter { it.length > prefix.length && it.startsWith(prefix, ignoreCase = true) }

    /** The words of [language] after which something is known. */
    internal fun words(language: KeyboardLanguage): Set<String> = of(language).keys

    private fun of(language: KeyboardLanguage) = if (language == KeyboardLanguage.German) german else english

    private fun read(text: String): Map<String, List<String>> =
        text.trimIndent().lines().associate { line -> line.substringBefore(':') to line.substringAfter(':').trim().split(' ') }

    private val german by lazy {
        read(
            """
            ich: bin habe kann hab war muss will glaube komme weiß würde möchte hätte freue wollte finde gehe hoffe brauche schicke melde wünsche denke
            du: hast bist kannst willst musst noch das mir heute auch magst weißt könntest kommst
            er: ist hat war kommt kann will hatte
            sie: ist hat sind haben war kommt können
            es: ist geht war gibt tut wird regnet wäre passt
            wir: haben sind können uns müssen treffen sehen gehen waren fahren könnten sollten
            ihr: habt seid könnt noch kommt wollt
            mir: ist geht auch das nicht bitte leid
            mich: auch schon freuen nicht sehr interessiert
            dir: auch das nicht gut geht noch einen
            dich: auch schon sehr noch nicht freuen
            uns: treffen morgen heute dann sehen um
            euch: auch noch allen einen
            hallo: ich wie zusammen Mama
            hi: ich wie
            hey: wie ich hast was
            guten: Morgen Abend Tag Appetit Rutsch
            gute: Nacht Idee Besserung Frage Fahrt Reise
            schönen: Tag Abend guten Urlaub Feierabend
            schönes: Wochenende Wetter Fest
            schöne: Grüße Weihnachten Ferien Woche
            liebe: Grüße dich Familie
            viele: Grüße Leute Sachen
            vielen: Dank lieben
            herzlichen: Glückwunsch Dank
            alles: Gute klar gut Liebe ok in
            frohe: Weihnachten Ostern
            frohes: Fest neues
            gutes: neues Gelingen
            neues: Jahr Handy
            viel: Spaß Glück Erfolg zu mehr Zeit
            danke: dir für schön ebenfalls auch
            dank: dir für
            bitte: nicht noch um schick
            wie: geht viel lange war spät ist kann
            geht: es das nicht heute sich mir leider
            geht's: dir euch
            was: ist machst hast war willst möchtest für ich
            wann: kommst bist geht hast treffen ist beginnt fährt
            wo: bist ist seid sind treffen warst
            wer: ist hat kommt war
            warum: nicht ist hast
            welche: Farbe Größe Aufgabe
            hast: du
            bist: du
            kannst: du
            willst: du
            musst: du
            magst: du
            weißt: du
            kommst: du
            machst: du
            könntest: du
            möchtest: du
            warst: du
            gehst: du
            brauchst: du
            meinst: du
            habt: ihr
            seid: ihr
            könnt: ihr
            wollt: ihr
            kommt: ihr heute noch auch
            haben: wir sie uns noch
            können: wir uns
            sollen: wir ich
            treffen: wir uns
            sehen: uns wir
            müssen: wir noch
            fahren: wir
            gehen: wir
            habe: ich gerade heute noch schon keine das es dich ein
            hab: ich gerade dich heute noch schon keine das es
            bin: ich gerade schon noch in auf heute gleich morgen nicht zu so um
            war: ich es gestern das ein heute sehr nicht
            kann: ich nicht heute dir man das leider
            muss: ich noch man heute morgen jetzt
            will: ich nicht das
            soll: ich das
            würde: ich mich gerne sagen
            möchte: ich nicht gerne
            hätte: ich gerne Zeit
            wäre: es super das schön ich
            wollte: ich dich nur fragen
            glaube: ich das schon nicht
            komme: ich gleich heute etwas später um gerade
            freue: mich ich
            weiß: nicht ich noch
            melde: mich dich
            schicke: dir ich es
            schick: mir es
            sag: mir Bescheid ihm
            gib: mir Bescheid
            ruf: mich an
            wünsche: dir euch ich
            hoffe: es du dir ich
            liebst: du
            danach: gehen noch
            noch: nicht einen ein mal was eine etwas zu
            nicht: mehr so vergessen schlimm gut
            nichts: mehr zu
            schon: wieder mal lange fertig
            ganz: gut viel
            sehr: gut schön gerne nett
            so: viel gegen lange ein schnell um weit
            zu: Hause spät dir viel mir
            nach: Hause der dem
            bis: morgen später dann bald gleich
            um: wie acht
            am: Wochenende Montag Dienstag Mittwoch Donnerstag Freitag Samstag Sonntag Abend besten
            heute: Abend noch nicht schon ist in
            morgen: Abend früh in um
            gestern: Abend war
            im: Moment Büro Auto Bett Zug
            in: der die den Ordnung einer
            auf: dem der jeden den dich
            mit: dem dir der mir
            für: dich die den mich
            von: der dir mir
            bei: mir dir der uns
            ohne: dich mich
            das: ist war geht wäre klingt nicht wird stimmt
            die: ganze Kinder ist
            der: ist Zug Bus
            den: ganzen
            ein: paar bisschen schönes Problem
            eine: Frage gute halbe Stunde
            einen: schönen guten Termin
            mein: Handy Bruder Vater Freund
            meine: Mutter Schwester Mama Freundin
            meiner: Mutter Schwester
            deine: Mutter Schwester Nummer
            dein: Handy Bruder Tag
            ist: es das ein nicht noch schon alles der gerade
            sind: wir die schon
            wird: es das schon
            gibt: es
            tut: mir
            leid: ich dass
            ja: ich das genau passt gerne
            nein: ich das
            ok: ich dann danke passt
            okay: ich dann danke passt
            passt: das dir ich danke
            dann: bis kann komme sehen ist
            aber: ich das nicht es
            und: ich dann die wie du
            oder: so nicht
            wenn: du ich es wir
            weil: ich es
            dass: du ich es wir
            ob: du ich es wir
            mal: sehen schauen wieder
            wieder: da mal nicht
            gerne: ich auch
            gerade: in im erst auf
            jetzt: noch nicht erst gleich
            gleich: da
            bald: wieder
            später: noch
            immer: noch wieder
            lass: uns mich
            wieso: nicht
            keine: Ahnung Zeit Lust Sorge
            kein: Problem Stress
            zum: Glück Geburtstag Beispiel Arzt Essen
            zur: Schule Arbeit Sicherheit Info
            vom: Handy
            halbe: Stunde
            halben: Stunde
            letzte: Woche Nacht
            letzten: Tage
            nächste: Woche Mal
            nächsten: Woche Tag Tage
            erst: um morgen
            paar: Minuten Tage
            bescheid: geben wenn sagen
            grüße: an und aus
            weihnachten: und euch
            warte: auf kurz
            stehe: vor im
            fahre: jetzt gerade
            gehe: jetzt heute
            """,
        )
    }

    private val english by lazy {
        read(
            """
            i: am have will was think can don't just love would want know need hope could got had should
            i'm: on not so sorry going at in just good fine
            i'll: be call let see do bring send
            i've: been got never
            you: are have can want know like need should there were doing
            you're: welcome right the not so
            he: is was has said will
            she: is was has said will
            it: is was will would looks works
            it's: a not so ok okay fine my the just
            we: can are have should could will need were
            we're: going on not
            they: are have were will
            that: is was would sounds you
            that's: great fine ok a so good what
            this: is weekend week morning evening one
            there: is are in at
            here: is are we
            what: are is do time about did happened
            what's: up the your going
            how: are is was about much do long many did
            when: are is do will you we
            where: are is do did
            who: is are was
            why: not are did is
            are: you we there they
            is: it there the that this he a not
            am: i on not so going at
            was: a it so the there
            were: you we
            do: you we not it
            don't: know have worry want forget think need
            did: you it we not
            didn't: know see have get
            does: it that
            can: you i we be not
            can't: wait believe do come find
            could: you we be
            would: be you like love
            will: be you do let call not
            should: be we i
            have: a you to been the no fun any
            has: been a to
            had: a to
            let: me us
            let's: go do meet see
            thank: you
            thanks: for a so
            good: morning night luck idea evening to job
            great: idea to thanks job
            happy: birthday to new for
            merry: Christmas
            sorry: for i about to
            see: you if the
            talk: to later soon
            call: you me
            take: care a it
            looking: forward for at
            forward: to
            going: to on well
            on: my the Monday Friday Saturday Sunday
            my: way phone mom place friend house
            in: the a my
            at: the home work my least
            to: the be go do get see you
            for: the you a me your
            from: the my work
            of: the course
            with: you me the my
            the: same way best weekend
            a: lot bit good great few little
            an: hour idea
            be: there late able
            not: sure a yet really the so
            so: much i sorry good far
            too: late much bad
            very: much good nice
            really: good like sorry want
            just: wanted got a let
            wanted: to
            want: to
            need: to a
            got: it a to
            get: back home there it
            go: to home for
            come: over to home back
            know: if what that how
            think: so about i we it
            hope: you so to
            love: you it to
            like: to that it
            miss: you
            feel: better free like
            course: i
            no: problem worries idea need one
            yes: i please of
            yeah: i that sure
            ok: thanks i cool
            okay: thanks i cool
            if: you i we it
            and: i then the you
            but: i it not
            or: not maybe
            back: to in home
            right: now
            next: week time year
            last: night week time
            later: today
            tomorrow: morning at evening
            tonight: at
            half: an
            few: minutes days
            all: the good day of
            new: year
            hello: how
            hi: how there
            hey: how what are
            please: let send call
            send: me you it
            bring: some the
            maybe: we i
            how's: it your
            """,
        )
    }
}
