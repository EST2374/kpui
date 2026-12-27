# The models of Isle's island

The house, in summer and under snow, the lighthouse, the mill and its sails, the rocks, the bench
and the fire's logs, the jetty, the boat, the trees of every season, the clouds and the gulls
are modelled in Blender, by `isle.py`.
They end up in `IsleModels.kt`; `IsleMeshes.kt` reads them and says where they stand, and
`IsleStage.kt` draws them. The land, the sea, the flame, the smoke and the apps' tiles are still
built in Kotlin, since they change with what the launcher shows.

    pip install bpy                    # Blender as a Python module
    python build.py                    # everything, in a few seconds
    python build.py --keep out         # the .blend and .glb files stay in out/
    python check.py out/*.glb          # what the app's way of drawing gets wrong in them

The shapes, colours and shade come from the weather's `kit.py` (`../weather/`), whose README has
the rules both share. What differs here:

- The island is turned by a finger and seen from every side. So nothing is left out because a
  camera could not see it, and every shape is a skin with nothing inside: a tower ends where its
  gallery begins, a rock is cut off at the ground.
- A window or a door is set into its wall, not laid on it (`cells` with a hole, `opened` for a
  round wall, then `inlay`): frame and glass lie in the wall's plane and beside each other. A
  patch before the wall loses against it in half the views, and on a `layer` above it shows
  through the building from behind.
- What changes its look, the lit windows and the lamp, is the same triangles again a hair
  further out (`LIFT`), drawn only when lit.
- A roof is cut where the walls under it stand, so no piece of it reaches from over the room to
  beyond the eaves.
- Winter comes two ways. Where snow has a shape, it is modelled: the house has a file of its
  own with snow in place of the tiles' faces, which hangs over the roof's edge here more and
  there less (`house(snowy=True)`). Where it only lies on something, the same triangles get
  another colour in Kotlin, by where they look (`snowy` in `IsleMeshes.kt`, on
  `Model3D.recolored`): the mill's cap, the lighthouse's roof and rock, the rocks, the bench.
  That costs no file and no triangle.
- What moves in itself is modelled in pieces, each with its joint at its origin, and turned in
  Kotlin: a gull is a body and two wings of an arm and a hand each (`gull_body`, `gull_wing`),
  which `IsleStage.kt` turns at the shoulder and the wrist. The places of the joints are in
  both, `GULL_SHOULDER` and `GULL_ARM` here and `GullShoulder` and `GULL_ARM` there; `IsleTest`
  holds them together.
- Shadows are cast by the simple meshes that `IsleMeshes.kt` keeps for it (`houseShadow`, ...):
  an outline is all a shadow needs. A model that changes its outline needs its mesh changed too.
- One unit is about a storey. The island has about 12,700 triangles with everything on it; a
  tree has about 200 to 300, a building 400 to 800, a gull 88.

## Drawn in the right order

The app has no depth buffer: it draws a model's triangles from the farthest middle to the
nearest. A model is right when that order is right from every side, and `check.py` counts where
it is not: it draws each file both ways from 144 sides and prints the pixels that differ, with
the triangles that cause them (`--save` writes the pictures). Run it after every change of a
shape; a model that is clean has a few dozen pixels in all its views together, one with a fault
thousands. What gets a model there:

- **Short pieces under an overhang.** An eave hides the top of its wall, a cap's rim the top of
  its tower. A wall in one piece has its middle far below, so it is drawn after the roof over
  it. The top of such a wall is a row of its own, cut where the roof's pieces are cut (`ROWS`
  and `ALONG` of the house), and the gables have a band along the roof.
- **One skin ends at the other.** Where a tower stands in its rock, a trunk in its crown, an
  axle in its cap or snow on a branch, both are cut along the line where they meet (`outside`,
  half a millimetre deep), so neither has anything inside the other. Before that both are made
  finer there (`finer`): a cut only finds what crosses an edge, and a large triangle passes
  through a small shape without one.
- **Long thin parts in `thirds`.** The two halves of a quad have their middles a third of its
  length apart, which along a sail's stock or a canvas beside it gives teeth. `thirds` makes
  three triangles of which the large one has its middle half way.
- **Level, not sunk.** A deck level with its rail, planks that lie against each other and a
  chimney that takes a tile's place in the roof need no order. A deck below its rail, a gap
  with grass behind it or a chimney through a roof's face do.
- **A tier ends in the one above.** A fir's skirt is drawn in under the next one and ends
  there; its hem must not reach into the skirt below.
- **Shade as one wall.** A wall in pieces has corners of its own in each piece; `shade` with
  `joined=True` gives corners in one place one shade, or the pieces show as squares.

What is left, and known: a few pixels where a trunk enters its crown, at the bare trees' forks
and where the boat's sails meet the mast.

To judge a change, look at the island large and from several sides: `IsleView` in a
`HeadlessWindow` at scale 4 with the stage turned, beside the pictures `IsleTest` leaves in
`examples/apps/build/isle/`. What is wrong only shows at that size.
