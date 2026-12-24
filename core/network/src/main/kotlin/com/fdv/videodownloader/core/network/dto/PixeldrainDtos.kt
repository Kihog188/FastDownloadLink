package com.fdv.videodownloader.core.network.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// Pixeldrain public API bodies. Every field is optional with a default; unknown keys are ignored.

@Serializable
data class PixeldrainFileDto(
    @SerialName("id") val id: String = "",
    @SerialName("name") val name: String = "",
    @SerialName("size") val size: Long = 0,
    @SerialName("mime_type") val mimeType: String = "",
    /** Relative to the API root, e.g. "/file/<id>/thumbnail". */
    @SerialName("thumbnail_href") val thumbnailHref: String = "",
    @SerialName("can_download") val canDownload: Boolean = true,
    @SerialName("availability") val availability: String = "",
    @SerialName("availability_message") val availabilityMessage: String = "",
)

@Serializable
data class PixeldrainListDto(
    @SerialName("success") val success: Boolean = true,
    @SerialName("id") val id: String = "",
    @SerialName("title") val title: String = "",
    @SerialName("files") val files: List<PixeldrainFileDto> = emptyList(),
)

@Serializable
data class PixeldrainErrorDto(
    @SerialName("success") val success: Boolean = false,
    @SerialName("value") val value: String = "",
    @SerialName("message") val message: String = "",
)
