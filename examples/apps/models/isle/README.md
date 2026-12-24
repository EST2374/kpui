# The models of Isle's island

The house, the lighthouse, the mill and its sails, the rocks, the bench and the fire's logs, the
jetty, the boat, the trees of every season and the clouds are modelled in Blender, by `isle.py`.
They end up in `IsleModels.kt`; `IsleMeshes.kt` reads them and says where they stand, and
`IsleStage.kt` draws them. The land, the sea, the flame, the smoke and the apps' tiles are still
built in Kotlin, since they change with what the launcher shows.

    pip install bpy                    # Blender as a Python module
    python build.py                    # everything, in a few seconds
    python build.py --keep out         # the .blend and .glb files stay in out/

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
- Shadows are cast by the simple meshes that `IsleMeshes.kt` keeps for it (`houseShadow`, ...):
  an outline is all a shadow needs. A model that changes its outline needs its mesh changed too.
- One unit is about a storey. The island has about 11,000 triangles with everything on it; a
  tree has about 200, a building 400 to 700.

To judge a change, look at the island large and from several sides: `IsleView` in a
`HeadlessWindow` at scale 4 with the stage turned, beside the pictures `IsleTest` leaves in
`examples/apps/build/isle/`. What is wrong only shows at that size.
