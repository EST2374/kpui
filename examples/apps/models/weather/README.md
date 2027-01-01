# The models of the weather's scene

The house and its rooms, the office, the train and the town it passes, the park, the forest of
the weekend, and the people who live the day in them are modelled in Blender, by the scripts here: so they can be changed
without starting over. They end up in Kotlin objects (`HouseModels.kt`, `MilaModels.kt`, ...),
since the example apps have no files of their own on their platforms. `DayStage.kt` draws them.

    pip install bpy                          # Blender as a Python module
    python build.py                          # everything, in half a minute
    python build.py --keep out office noah   # only these, and their files stay in out/

The `.blend` files that `--keep` leaves open in Blender, the `.glb` files in the animation viewer
(`./gradlew :examples:desktop:runViewer`). `WeatherTest` pictures every hour, and everybody in
it, in `examples/apps/build/weather/`.

| Script | What it holds |
| --- | --- |
| `kit.py` | shapes, colours, shade, bones, and writing the files small |
| `house.py` | the house that three rooms share, its window, lamp and garden |
| `bedroom.py`, `kitchen.py`, `living.py`, `office.py` | the rooms, and what people do there |
| `park.py`, `train.py` | outside; the runner runs in the park and walks (`Walk`) in the forest |
| `forest.py` | the forest the people walk through at the weekend: the park's trees closer together, ferns, toadstools, a fallen trunk |
| `person.py` | the bones everybody has, what they can wear, and the people themselves (`CAST`) |
| `cast.py` | everybody in every scene |

## Somebody new

Add a `Who` to `CAST` in `person.py`: skin, hair and how it is worn, build, beard or glasses, and
the colours for the night, the armchair, the desk and the park. Movements are made for the bones
and fit everybody. Then add them to `ScenePerson` and `WeatherModels.people`. Each takes about
400 KB of files, 550 KB of source as base64 text.

## Rules

- One unit is as in the app's scene, y up, people looking along z. The camera stands in front and
  never moves, so what it cannot see is left out (`seen`).
- Colours sit on the vertices, with the shade in corners worked out once and multiplied in
  (`Model.shade`). There are no pictures to load, and no light to work out for it. Large areas are
  no lighter than about 0xD0: the noon sun would burn them out.
- kpui sorts triangles by their distance. What lies flat on something else, a picture on a wall,
  is a file of its own and drawn on a `layer` above it.
- The same sorting is why no triangle may be long beside small ones, and why two faces never lie
  in one plane: the far end of a long triangle comes out in front of what stands on it, as a
  shard. Large flat things (a ceiling, the roof's underside, a wall of the train) are sheets cut
  into pieces about as large as what stands near them, with nothing behind them that the camera
  cannot see (`facing`, `sliced`, `without`).
- A shape ends where the next one begins: a fir's skirt stops at the underside of the skirt
  above it, both in one ring, instead of running on inside it as a whole cone. What is inside
  another shape is never seen, but it is sorted with what is, and comes out through it.
- A line between two colours is cut into the shape (`cuts` of `Model.add`), not left to the
  triangles' corners, which would draw it as teeth. Where one colour runs into the next, the
  paint changes slowly instead: no noise finer than the triangles.
- What lies close on something else is its colour, not a second skin over it: hair on a head, a
  collar on a jumper, a jumper over trousers, a band around hair are each melted into one skin
  (`head`, `dressed` in `person.py`), and a cut line of any shape (`bordered`) divides the
  colours. Two skins a centimetre apart are sorted now this way, now that, and each shows
  through the other in teeth. What has to stay a skin of its own ends in the other one
  (`outside`): a neck in its collar, a leg in its shoe.
- Two skins that meet where it is seen end at each other, and neither goes on under the other:
  a neck ends at the top of its collar (`outside`, half a millimetre under it), that top goes
  down into a well where the neck stands on it (`Model.sink_under`), and the neck's foot moves
  as the cloth under it does (`Model.moves_as`), so that a head that turns or bows does not lift
  it off. A neck that went a centimetre into its collar was sorted with the collar's top, and
  each came through the other in teeth. A hole instead of the well shows what is behind the
  figure as soon as the two move apart.
- Who sits, sits on the cushion and not in it: a thigh that goes into a seat comes out of it in
  shards.
- A hand has a thumb and four fingers, tubes that end in the palm (`hands` in `person.py`); its
  `curl` closes it. From 0.7 on it is a fist and one lump: fingers that lie on each other are
  melted. Whoever holds something small or stretches has fists, an open hand is for a book, a
  keyboard and a blanket: on a phone a hand is eight pixels, and spread fingers there are fuzz.
- What is round is made round (`cloud` for leaves, `lathe`, a closed `tube` for a frame) and then
  evened (`melt` with `even`), rather than left with the lumps of a coarse mesh.
- What stands still costs next to nothing after the first frame, what moves is worked out in
  every frame: people have about 2,000 triangles, and all that passes the train about 4,000.
- Snow is not in the files but for the heaps on the roofs (`snow`): the app paints what stands
  outside white where it faces up (`Outside` in `WeatherModels.kt`), so a floor in the same file as a
  roof needs its place left out there.
- A movement starts where it ends.
