package dev.kpui

/**
 * Marks API that is public but not yet stable: what a platform host or a renderer implements
 * (`WindowHost`, `Scene` and `SceneRenderer`, the text system, font system and shaper) and tools
 * such as the inspector. It is there to be used, and may change in a minor release before 1.0
 * with a note in the changelog. What applications write against (views, state, elements and
 * styling, layout, input, lists, popovers, actions, components) is not marked; see
 * docs/STABILITY.md.
 */
@RequiresOptIn(
    level = RequiresOptIn.Level.WARNING,
    message = "Experimental kpui API for hosts, renderers and tools; it may change in a minor release.",
)
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.CLASS, AnnotationTarget.PROPERTY, AnnotationTarget.FUNCTION, AnnotationTarget.TYPEALIAS)
annotation class ExperimentalKpuiApi
