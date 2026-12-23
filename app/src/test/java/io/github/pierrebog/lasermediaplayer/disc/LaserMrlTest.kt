package io.github.pierrebog.lasermediaplayer.disc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The MRLs laser.c gives, and those LMP makes from them. */
class LaserMrlTest {

    @Test
    fun rowsAreToldByTheirMrl() {
        fun kindAndMode(mrl: String) = LaserMrl.rowOf(mrl)?.let { it.kind to it.mode }

        assertEquals(DiscKind.CD_AUDIO to PlayMode.DIRECT, kindAndMode("cdda://laser/12"))
        assertEquals(DiscKind.DVD_VIDEO to PlayMode.MENUS, kindAndMode("laser/dvd://12"))
        assertEquals(DiscKind.DVD_VIDEO to PlayMode.NO_MENUS, kindAndMode("laser/dvdsimple://12#3"))
        assertEquals(DiscKind.DVD_AUDIO to PlayMode.DIRECT, kindAndMode("laser/dvda://12"))
        assertEquals(DiscKind.BLURAY to PlayMode.MENUS, kindAndMode("laser/bluray://12"))
        assertEquals(DiscKind.VIDEO_CD to PlayMode.DIRECT, kindAndMode("vcd://laser/12"))
        assertEquals(DiscKind.VIDEO_CD to PlayMode.DIRECT, kindAndMode("svcd://laser/12"))
        assertEquals(DiscKind.DATA to PlayMode.DIRECT, kindAndMode("laser-dir://12/"))
    }

    @Test
    fun otherMrlsAreNoRow() {
        assertNull(LaserMrl.rowOf("file:///sdcard/film.mkv"))
        assertNull(LaserMrl.rowOf("laser/dvd://"))
        assertNull(LaserMrl.rowOf("laser-dir://12"))
        assertNull(LaserMrl.rowOf("laser-dir://12/Films"))
    }

    @Test
    fun playbackPutsItsOwnDescriptor() {
        assertEquals("laser/dvd://57", LaserMrl.withFd("laser/dvd://12", 57))
        assertEquals("laser/dvdsimple://57#3", LaserMrl.withFd("laser/dvdsimple://12#3", 57))
        assertEquals("cdda://laser/57", LaserMrl.withFd("cdda://laser/12", 57))
        assertNull(LaserMrl.withFd("laser/dvd://", 57))
    }

    @Test
    fun descriptorOfADataDiscIsBeforeThePath() {
        /* The digits ending a file's name are not a descriptor. */
        assertEquals("laser://57/Film%202", LaserMrl.withFd("laser://12/Film%202", 57))
        assertEquals("laser-dir://57/S%C3%A9rie%201", LaserMrl.withFd("laser-dir://12/S%C3%A9rie%201", 57))
        assertEquals("laser-dir://57/", LaserMrl.withFd("laser-dir://12/", 57))
    }

    @Test
    fun startingTitleIsReplaced() {
        assertEquals("laser/dvdsimple://12#5", LaserMrl.withTitle("laser/dvdsimple://12#3", 5))
        assertEquals("laser/dvdsimple://12#5", LaserMrl.withTitle("laser/dvdsimple://12", 5))
        assertEquals("laser/dvdsimple://12", LaserMrl.withTitle("laser/dvdsimple://12#3", null))
        assertEquals(3, LaserMrl.titleOf("laser/dvdsimple://12#3"))
        assertNull(LaserMrl.titleOf("laser/dvdsimple://12"))
    }

    @Test
    fun pathOfADataDiscsEntry() {
        assertEquals("/Vid%C3%A9os/a.mp4", LaserMrl.dataPathOf("laser://12/Vid%C3%A9os/a.mp4"))
        assertEquals("/", LaserMrl.dataPathOf("laser-dir://12/"))
        assertNull(LaserMrl.dataPathOf("laser-dir://12"))
        assertNull(LaserMrl.dataPathOf("laser/dvd://12"))
    }
}
