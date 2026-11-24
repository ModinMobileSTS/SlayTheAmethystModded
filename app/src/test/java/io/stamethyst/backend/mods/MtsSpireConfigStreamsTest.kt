package io.stamethyst.backend.mods

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.*
import java.lang.reflect.InvocationTargetException
import java.net.URLClassLoader
import java.util.Properties

class MtsSpireConfigStreamsTest {
    @get:Rule val tmp = TemporaryFolder()

    /** Retain the actual descriptor past the call so GC/finalization cannot make a leak test pass. */
    private class ObservedProperties(val failIO: Boolean) : Properties() {
        lateinit var input: FileInputStream
        lateinit var output: FileOutputStream
        val failure = IOException("config I/O failed")
        override fun load(stream: InputStream) {
            input = stream as FileInputStream
            if (failIO) throw failure
            super.load(stream)
        }
        override fun store(stream: OutputStream, comments: String?) {
            output = stream as FileOutputStream
            if (failIO) throw failure
            super.store(stream, comments)
        }
    }

    @Test fun installedConfigClosesItsStreamsAndPreservesValuesAndFailures() {
        val source = listOf("src/main/assets", "app/src/main/assets").map { File(it, "components/mods/ModTheSpire.jar") }.first(File::isFile)
        val jar = source.copyTo(File(tmp.root, "ModTheSpire.jar"))
        assertTrue(MtsLoaderCrashPatcher.ensurePatchedMtsJar(jar))
        assertFalse(MtsLoaderCrashPatcher.ensurePatchedMtsJar(jar))
        URLClassLoader(arrayOf(jar.toURI().toURL()), null).use { loader ->
            val cls = loader.loadClass("com.evacipated.cardcrawl.modthespire.lib.SpireConfig")
            val home = System.getProperty("user.home")
            val config = try {
                System.setProperty("user.home", tmp.root.path)
                cls.getConstructor(String::class.java, String::class.java).newInstance("SpireConfigTest", "data")
            } finally {
                System.setProperty("user.home", home)
            }
            val props = cls.getDeclaredField("properties").apply { isAccessible = true }
            val ok = ObservedProperties(false)
            props.set(config, ok)
            ok.setProperty("test", "中文=value")
            cls.getMethod("save").invoke(config)
            assertFalse("save leaked the file descriptor", ok.output.fd.valid())
            ok.clear()
            cls.getMethod("load").invoke(config)
            assertFalse("load leaked the file descriptor", ok.input.fd.valid())
            assertEquals("中文=value", ok.getProperty("test"))

            val broken = ObservedProperties(true)
            props.set(config, broken)
            for (method in listOf("load", "save")) {
                try {
                    cls.getMethod(method).invoke(config)
                    fail("Expected $method to propagate the original exception")
                } catch (e: InvocationTargetException) {
                    assertSame(broken.failure, e.cause)
                }
                val fd = if (method == "load") broken.input.fd else broken.output.fd
                assertFalse("$method leaked after an exception", fd.valid())
            }
        }
    }
}
