package dev.kpui.examples.platform

import java.io.File

class JavaProgramsTest : ProgramsTest(JavaPrograms, { JavaHeldFile(File(it)) })
