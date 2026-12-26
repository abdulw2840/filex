package com.filex.app.core.net.share

import org.apache.ftpserver.filesystem.nativefs.NativeFileSystemFactory
import org.apache.ftpserver.ftplet.FileSystemFactory
import org.apache.ftpserver.ftplet.FileSystemView
import org.apache.ftpserver.ftplet.FtpFile
import org.apache.ftpserver.ftplet.User
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * The files the FTP server works with, each checked by [ShareGuard] whenever it's used. Every FTP command gets its
 * files here, so none can miss the check; a refused file looks like it doesn't exist, and listings leave it out.
 */
internal class FtpFiles(private val guard: ShareGuard) : FileSystemFactory {
    private val native = NativeFileSystemFactory().apply { isCreateHome = false; isCaseInsensitive = false }

    override fun createFileSystemView(user: User?): FileSystemView = View(native.createFileSystemView(user))

    private inner class View(private val v: FileSystemView) : FileSystemView {
        override fun getHomeDirectory(): FtpFile = Guarded(v.homeDirectory)
        override fun getWorkingDirectory(): FtpFile = Guarded(v.workingDirectory)
        override fun getFile(name: String?): FtpFile = Guarded(v.getFile(name))
        override fun changeWorkingDirectory(dir: String?): Boolean = Guarded(v.getFile(dir)).visible && v.changeWorkingDirectory(dir)
        override fun isRandomAccessible(): Boolean = v.isRandomAccessible
        override fun dispose() = v.dispose()
    }

    /** [listed]: already checked while listing its folder. Made anew for every command, so the answer never gets old. */
    private inner class Guarded(private val f: FtpFile, listed: Boolean = false) : FtpFile {
        private val real: File get() = f.physicalFile as File
        val visible: Boolean by lazy(LazyThreadSafetyMode.NONE) { listed || guard.allowed(real) }

        override fun getAbsolutePath(): String = f.absolutePath
        override fun getName(): String = f.name
        override fun isHidden(): Boolean = f.isHidden
        override fun isDirectory(): Boolean = visible && f.isDirectory
        override fun isFile(): Boolean = visible && f.isFile
        override fun doesExist(): Boolean = visible && f.doesExist()
        override fun isReadable(): Boolean = visible && f.isReadable
        override fun isWritable(): Boolean = visible && f.isWritable
        override fun isRemovable(): Boolean = guard.removable(real) && f.isRemovable
        override fun getOwnerName(): String = f.ownerName
        override fun getGroupName(): String = f.groupName
        override fun getLinkCount(): Int = f.linkCount
        override fun getLastModified(): Long = if (visible) f.lastModified else 0
        override fun setLastModified(time: Long): Boolean = visible && f.isWritable && f.setLastModified(time)
        override fun getSize(): Long = if (visible) f.size else 0
        override fun getPhysicalFile(): Any = f.physicalFile
        override fun mkdir(): Boolean = visible && f.mkdir()
        override fun delete(): Boolean = guard.removable(real) && f.delete()
        override fun move(to: FtpFile?): Boolean {
            val dest = to as? Guarded ?: return false
            return guard.removable(real) && dest.visible && f.move(dest.f)
        }
        override fun listFiles(): List<FtpFile>? = if (!visible) null else guard.entriesOf(real).let { ok -> f.listFiles()?.filter { ok(it.physicalFile as File) }?.map { Guarded(it, listed = true) } }
        override fun createOutputStream(offset: Long): OutputStream = if (visible) f.createOutputStream(offset) else gone()
        override fun createInputStream(offset: Long): InputStream = if (visible) f.createInputStream(offset) else gone()
        private fun gone(): Nothing = throw IOException("Not available")
    }
}
