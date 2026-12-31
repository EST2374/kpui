package dev.kpui.examples.apps.weather

import dev.kpui.*
import kotlin.io.encoding.Base64

/**
 * Who lives the day of the weather's scene. Each has a face, hair and build of their own and
 * something to wear for every hour, from pyjamas to running shoes; they share their movements.
 */
enum class ScenePerson(val label: String) {
    Mila("Mila"),
    Noah("Noah"),
    Amara("Amara"),
    Emil("Emil"),
}

/** The files from Blender (`examples/apps/models/weather`), each read when first asked for and once for the whole app. */
internal object WeatherModels {
    /** The lawn, mottled: each corner of its grid a little lighter, yellower or deeper, so the grass is not one flat green. */
    val lawn = lawn(rgb(0x5F9876), rgb(0x86B377), rgb(0x377359))

    /** The forest's floor: moss, with old needles and leaves here and there. */
    val forestFloor by lazy { lawn(rgb(0x4E8160), rgb(0x86A86A), rgb(0x6A5A44)) }

    /** The same under snow, with a blue hollow here and there. */
    val snowyLawn by lazy { lawn(Snow, Snow.mix(Color.White, 0.3f), rgb(0xA9BCD8)) }

    private fun lawn(grass: Color, light: Color, deep: Color) = Mesh().also { lawn ->
        val segments = 24
        val width = 90f
        val depth = 34f
        for (row in 0..segments) {
            for (column in 0..segments) {
                val x = -width / 2f + width * column / segments
                val z = depth / 2f - depth * row / segments - 8f
                val k = row * 101 + column
                val color = grass.mix(light, hash(k, 70) * 0.45f).mix(deep, hash(k, 71) * 0.35f)
                lawn.vertex(x, 0f, z, 0f, 1f, 0f, color)
            }
        }
        for (row in 0 until segments) {
            for (column in 0 until segments) {
                val a = row * (segments + 1) + column
                lawn.triangle(a, a + 1, a + segments + 2)
                lawn.triangle(a, a + segments + 2, a + segments + 1)
            }
        }
    }

    // What throws the buildings' shadows: their outlines are enough for it.
    val houseShadow by lazy {
        val gable = Path().moveTo(-3.9f, 0f).lineTo(3.9f, 0f).lineTo(0f, -1.6f).close()
        Mesh().add(Mesh.box(6.8f, 3f, 3.3f, Color.Black)).add(Mesh.extrude(gable, 3.6f, Color.Black), Transform3D().translate(0f, 2.8f, 0f))
    }
    val officeShadow by lazy { Mesh().add(Mesh.box(7.1f, 3.4f, 3.5f, Color.Black)) }

    // Snow lies on the roof and on the slab before the room, not in it.
    val house = outside({ it.y > 2.9f || it.z > 1.66f }) { HouseModels.house }
    val houseWindow by model { HouseModels.window }
    val houseSill by model { HouseModels.sill }
    val houseLights by model { HouseModels.lights }
    val garden = outside { HouseModels.garden }
    val houseSnow by model { HouseModels.snow }

    val bedroom = RoomModels({ BedroomModels.paper }, { BedroomModels.frames }, { BedroomModels.wall }, { BedroomModels.things })
    val quilt by model { BedroomModels.quilt }
    val kitchen = RoomModels({ KitchenModels.paper }, { KitchenModels.frames }, { KitchenModels.wall }, { KitchenModels.things })
    val living = RoomModels({ LivingModels.paper }, { LivingModels.frames }, { LivingModels.wall }, { LivingModels.things })
    val cat by model { LivingModels.cat }
    val officeShell = outside({ it.y > 2.75f || it.z > 1.66f }) { OfficeModels.shell }
    val office = RoomModels({ OfficeModels.shell }, { OfficeModels.frames }, { OfficeModels.wall }, { OfficeModels.things })
    val officeLights by model { OfficeModels.lights }
    val officeSnow by model { OfficeModels.snow }

    val ballast = outside(depth = 0.75f) { TrainModels.ballast }
    val sleepers = outside(depth = 0.5f) { TrainModels.sleepers }
    val rails by model { TrainModels.rails }
    val town = outside { TrainModels.town }
    val townFronts = outside { TrainModels.fronts }
    val townGlass by model { TrainModels.glass }
    val townLit by model { TrainModels.lit }
    val line = outside { TrainModels.line }
    val verge = outside { TrainModels.verge }
    val carriageInside by model { TrainModels.inside }
    val carriageLamps by model { TrainModels.lamps }
    val carriage = outside({ it.y > 2.6f }) { TrainModels.shell }

    val parkPath = outside(depth = 0.7f) { ParkModels.path }
    val parkFront = outside { ParkModels.front }
    val park = outside { ParkModels.park }
    val parkLamp by model { ParkModels.lamp }

    val forestWay = outside(depth = 0.6f) { ForestModels.way }
    val forestFront = outside { ForestModels.front }
    val forest = outside { ForestModels.forest }

    private val people = arrayOf(
        PersonModels({ MilaModels.runner }, { MilaModels.reader }, { MilaModels.sleeper }, { MilaModels.riser }, { MilaModels.worker }),
        PersonModels({ NoahModels.runner }, { NoahModels.reader }, { NoahModels.sleeper }, { NoahModels.riser }, { NoahModels.worker }),
        PersonModels({ AmaraModels.runner }, { AmaraModels.reader }, { AmaraModels.sleeper }, { AmaraModels.riser }, { AmaraModels.worker }),
        PersonModels({ EmilModels.runner }, { EmilModels.reader }, { EmilModels.sleeper }, { EmilModels.riser }, { EmilModels.worker }),
    )

    fun of(person: ScenePerson): PersonModels = people[person.ordinal]

    /** The movement of [model] called [name]. */
    fun clip(model: Model3D, name: String): ModelAnimation {
        val all = model.animations
        for (k in all.indices) if (all[k].name == name) return all[k]
        error("No movement \"$name\" in the model, only ${all.map { it.name }}")
    }
}

/** A room's walls, what is fixed to them, what hangs on them and lies on the floor, and its furniture. */
internal class RoomModels(paper: () -> Array<String>, frames: () -> Array<String>, wall: () -> Array<String>, things: () -> Array<String>) {
    val paper by model(paper)
    val frames by model(frames)
    val wall by model(wall)
    val things by model(things)
}

/** One of the people out for a run, in the armchair, asleep, up in pyjamas, and dressed for work. */
internal class PersonModels(
    runner: () -> Array<String>,
    reader: () -> Array<String>,
    sleeper: () -> Array<String>,
    riser: () -> Array<String>,
    worker: () -> Array<String>,
) {
    val runner by model(runner)
    val reader by model(reader)
    val sleeper by model(sleeper)
    val riser by model(riser)
    val worker by model(worker)
}

/** The colour of lying snow, darker than white as the sun and the sky light it on top of that. */
internal val Snow = rgb(0xCFD9EA)

/** Something that stands outside, as it is and with snow on it, each made when first asked for. */
internal class Outside(plain: Lazy<Model3D>, snowy: Lazy<Model3D>) {
    private val plain by plain
    private val snowy by snowy

    /** It at an hour when snow lies, or none. */
    fun under(snow: Boolean): Model3D = if (snow) snowy else plain
}

// Snow lies on what faces up [where] it falls, [depth] thick: all of it white at 1. The files hold
// no snow, only the colours change, so that a winter costs no download.
private fun outside(where: (Point3D) -> Boolean = { true }, depth: Float = 1f, text: () -> Array<String>): Outside {
    val plain = model(text)
    return Outside(plain, lazy {
        plain.value.recolored { place, up, color ->
            val lies = ((up.y - 0.1f) / 0.45f).coerceIn(0f, 1f)
            if (lies == 0f || !where(place)) color else color.mix(Snow, lies * lies * (3f - 2f * lies) * depth)
        }
    })
}

// A .glb file kept as pieces of base64, read when first asked for.
private fun model(text: () -> Array<String>): Lazy<Model3D> = lazy { Model3D.gltf(Base64.decode(text().joinToString(""))) }
