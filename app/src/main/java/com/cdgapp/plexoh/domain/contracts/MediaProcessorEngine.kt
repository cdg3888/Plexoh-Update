package com.cdgapp.plexoh.domain.contracts

import com.cdgapp.plexoh.domain.model.EngineStatus
import com.cdgapp.plexoh.domain.model.MediaFormatOption
import com.cdgapp.plexoh.domain.model.MediaProcessOutput
import kotlinx.coroutines.flow.StateFlow

/**
 * Pure contract for media format conversion and audio/video track muxing
 * using generic commands, decoupled from any specific processing library.
 */
interface MediaProcessorEngine {
    val processorStatus: StateFlow<EngineStatus>

    suspend fun executeCommand(
        command: List<String>,
        onProgress: (Float) -> Unit = {}
    ): Result<MediaProcessOutput>

    suspend fun mergeAudioVideo(
        videoPath: String,
        audioPath: String,
        outputPath: String,
        onProgress: (Float) -> Unit = {}
    ): Result<String>

    suspend fun convertMedia(
        inputPath: String,
        outputPath: String,
        targetFormat: MediaFormatOption,
        onProgress: (Float) -> Unit = {}
    ): Result<String>

    suspend fun convertAudioWithTags(
        inputPath: String,
        outputPath: String,
        targetFormat: MediaFormatOption,
        title: String,
        artist: String?,
        thumbnailUrl: String?,
        onProgress: (Float) -> Unit = {}
    ): Result<String> = convertMedia(inputPath, outputPath, targetFormat, onProgress)
}
