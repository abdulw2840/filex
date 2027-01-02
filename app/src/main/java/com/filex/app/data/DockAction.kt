package com.filex.app.data

/** What can be done with selected files besides copying, moving, renaming and deleting. The dock holds the ones the user picked. */
enum class DockAction(val label: String) {
    SHARE("Share"),
    LOCALSEND("LocalSend"),
    TELEDRIVE("TeleDrive"),
    VAULT("Vault"),
    COMPRESS("Compress"),
    EXTRACT("Extract"),
    LOOK_INSIDE("Look inside"),
    OPEN_WITH("Open with"),
    TEXT_EDITOR("Text editor"),
    PDF_TOOLS("PDF tools"),
    MEDIA_TOOLS("Media tools"),
    PROPERTIES("Properties"),
    COPY_PATH("Copy path"),
    CHECKSUM("Checksum"),
    BOOKMARK("Bookmark"),
    TOOLS("More tools");

    companion object {
        val STANDARD = listOf(SHARE, LOCALSEND, COMPRESS, PROPERTIES, COPY_PATH, VAULT, TOOLS)

        /** The saved dock. Nothing saved is the standard one; names that don't exist (any more) are left out, each counts once. */
        fun read(saved: String?): List<DockAction> =
            if (saved == null) STANDARD else saved.split(',').mapNotNull { name -> entries.firstOrNull { it.name == name.trim() } }.distinct()

        fun write(actions: List<DockAction>) = actions.joinToString(",") { it.name }
    }
}
