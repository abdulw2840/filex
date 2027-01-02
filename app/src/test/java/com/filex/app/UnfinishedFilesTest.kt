package com.filex.app

import com.filex.app.core.cleaner.Cleaner
import com.filex.app.util.FileNames
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The cleaner never offers to delete what filex is still writing. */
class UnfinishedFilesTest {
    @Test fun what_filex_is_writing_is_recognized() {
        for (n in listOf(
            ".Film 1080p.mp4.1798894643654.filex-download", FileNames.temp("notes.txt", "filex-part"), FileNames.temp("clip.mp4", "filex-part.mp4"),
            ".backup.7z.filex-part", ".backup.7z.filex-part.003", ".filex-1a2b3c4d.tar-part",
        )) assertTrue(n, Cleaner.unfinished(n))
    }

    @Test fun your_own_files_are_not() {
        for (n in listOf("Film.mp4", "my.filex-part", "list.filex-download", ".nomedia", ".hidden.part", "x.tar-part", ".x.tar-part", "")) assertFalse(n, Cleaner.unfinished(n))
    }
}
