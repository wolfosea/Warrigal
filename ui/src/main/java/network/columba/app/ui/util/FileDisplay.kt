package network.columba.app.ui.util

import network.columba.app.ui.theme.Ph
import androidx.compose.ui.graphics.vector.ImageVector
import java.util.Locale

/**
 * Get the appropriate Material icon for a MIME type.
 *
 * @param mimeType The MIME type to get an icon for
 * @return An ImageVector icon appropriate for the file type
 */
fun fileIconForMimeType(mimeType: String): ImageVector =
    when {
        mimeType.startsWith("application/pdf") -> Ph.PictureAsPdf
        mimeType.startsWith("text/") -> Ph.Description
        mimeType.startsWith("audio/") -> Ph.AudioFile
        mimeType.startsWith("video/") -> Ph.VideoFile
        mimeType.contains("zip") ||
            mimeType.contains("compressed") ||
            mimeType.contains("archive") ||
            mimeType.contains("tar") ||
            mimeType.contains("gzip") -> Ph.FolderZip
        else -> Ph.InsertDriveFile
    }

/**
 * Format file size in human-readable format.
 *
 * @param bytes The file size in bytes
 * @return A formatted string like "1.5 KB" or "512 B"
 */
fun formatFileSize(bytes: Int): String =
    when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    }
