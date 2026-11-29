package com.example.data.remote

import android.content.Context
import com.aistudio.dubstudio.vmqxrt.model.SubtitleSegment
import com.example.R
import com.example.data.model.VideoProject
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class FirestoreProjectRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(): String {
        return auth.currentUser?.uid?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Bạn cần đăng nhập Google trước khi truy cập dữ liệu Firestore.")
    }

    private fun sanitizeDocumentId(rawId: String, fallbackPrefix: String): String {
        val cleaned = rawId.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").take(120)
        return cleaned.ifBlank { "${fallbackPrefix}_${System.currentTimeMillis()}" }
    }

    fun observeProjects(userId: String): Flow<List<CloudProject>> = flow {
        val uid = requireUserId()
        check(uid == userId) { "Phiên đăng nhập đã thay đổi; từ chối đọc dữ liệu của người dùng khác." }
        val path = "users/$uid/projects"
        emitAll(
            db.collection("users")
                .document(uid)
                .collection("projects")
                .orderBy("updatedAt", Query.Direction.DESCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        CloudProject::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun ensureUserProfile(): Result<Unit> {
        val user = auth.currentUser
            ?: return Result.failure(IllegalStateException("Người dùng chưa đăng nhập Google."))
        val uid = user.uid
        val path = "users/$uid"
        return try {
            val docRef = db.collection("users").document(uid)
            val existingSnap = docRef.get().await()
            val safeName = (user.displayName ?: "Người dùng XT Thoáng AI").trim().take(100)
            val safeEmail = user.email?.trim()?.takeIf { it.isNotEmpty() }?.take(254)

            if (!existingSnap.exists()) {
                val payload = mapOf(
                    "userId" to uid,
                    "displayName" to safeName,
                    "email" to safeEmail,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null }
                docRef.set(payload).await()
            } else {
                val updatePayload = mapOf(
                    "displayName" to safeName,
                    "email" to safeEmail,
                    "updatedAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null }
                docRef.update(updatePayload).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun syncProjectToCloud(
        project: VideoProject,
        segments: List<SubtitleSegment>
    ): Result<Unit> {
        val currentUid = auth.currentUser?.uid
        val safeProjectId = sanitizeDocumentId(project.id, "proj")
        var activePath = "users/${currentUid ?: "unauthenticated"}/projects/$safeProjectId"
        return try {
            val uid = requireUserId()
            val safeTitle = project.title.trim().ifBlank { "Dự án chưa đặt tên" }.take(200)
            val safeUri = project.videoUri.trim().take(1000)
            val safeDuration = project.durationMs.coerceIn(0L, 86_400_000L)
            val safeVoiceId = project.dubbingConfig.voiceId.trim().ifBlank { "vi-VN-HoaiMyNeural" }.take(100)
            val safeVoiceName = project.dubbingConfig.voiceName.trim().ifBlank { "Hoài Mỹ (Nữ - Miền Bắc)" }.take(120)
            val safeSegments = segments.take(5000)

            val projectRef = db.collection("users")
                .document(uid)
                .collection("projects")
                .document(safeProjectId)
            activePath = projectRef.path

            val existingProj = projectRef.get().await()
            val mutableFields = mapOf<String, Any>(
                "title" to safeTitle,
                "videoUri" to safeUri,
                "durationMs" to safeDuration,
                "aspectRatio" to project.aspectRatio.name,
                "translationEngine" to project.translationEngine.name,
                "voiceId" to safeVoiceId,
                "voiceName" to safeVoiceName,
                "speechRate" to project.dubbingConfig.speechRate.toDouble().coerceIn(0.5, 2.5),
                "pitch" to project.dubbingConfig.pitch.toDouble().coerceIn(0.5, 2.0),
                "originalAudioVolume" to project.dubbingConfig.originalAudioVolume.toDouble().coerceIn(0.0, 1.0),
                "dubVoiceVolume" to project.dubbingConfig.dubVoiceVolume.toDouble().coerceIn(0.0, 2.0),
                "maskYPercent" to project.maskConfig.yPercent.toDouble().coerceIn(0.0, 100.0),
                "maskHeightPercent" to project.maskConfig.heightPercent.toDouble().coerceIn(1.0, 50.0),
                "maskOpacity" to project.maskConfig.opacity.toDouble().coerceIn(0.0, 1.0),
                "subtitleFontSizeSp" to project.subtitleConfig.fontSizeSp.coerceIn(8, 72),
                "sample" to project.isSample,
                "segmentCount" to safeSegments.size,
                "updatedAt" to FieldValue.serverTimestamp()
            )

            if (existingProj.exists()) {
                projectRef.update(mutableFields).await()
            } else {
                val createFields = mutableFields.toMutableMap().apply {
                    put("userId", uid)
                    put("createdAt", FieldValue.serverTimestamp())
                }
                projectRef.set(createFields).await()
            }

            // Đồng bộ danh sách phụ đề thuộc dự án (xóa phụ đề thừa và cập nhật/tạo phụ đề mới)
            val segmentsCol = projectRef.collection("segments")
            activePath = segmentsCol.path
            val existingSegmentsSnap = segmentsCol.get().await()
            val existingIds = existingSegmentsSnap.documents.map { it.id }.toSet()
            val targetIds = safeSegments.indices.map { idx -> "seg_${idx + 1}" }.toSet()

            val batch = db.batch()
            existingIds.filter { it !in targetIds }.forEach { obsoleteId ->
                batch.delete(segmentsCol.document(obsoleteId))
            }

            safeSegments.forEachIndexed { idx, seg ->
                val segDocId = "seg_${idx + 1}"
                val segRef = segmentsCol.document(segDocId)
                val safeStart = seg.startTimeMs.coerceIn(0L, 86_400_000L)
                val safeEnd = seg.endTimeMs.coerceIn(safeStart, 86_400_000L)
                val segMutable = mapOf<String, Any>(
                    "indexNumber" to seg.indexNumber.coerceIn(0, 10000),
                    "startTimeMs" to safeStart,
                    "endTimeMs" to safeEnd,
                    "originalChinese" to seg.originalChinese.take(2000),
                    "vietnameseText" to seg.vietnameseText.take(2000),
                    "edited" to seg.isEdited,
                    "approved" to seg.isApproved,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                if (segDocId in existingIds) {
                    batch.update(segRef, segMutable)
                } else {
                    val segCreate = segMutable.toMutableMap().apply {
                        put("userId", uid)
                        put("projectId", safeProjectId)
                        put("createdAt", FieldValue.serverTimestamp())
                    }
                    batch.set(segRef, segCreate)
                }
            }
            batch.commit().await()

            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, activePath)
            Result.failure(e)
        }
    }

    suspend fun fetchProjectSegments(projectId: String): Result<List<CloudSubtitleSegment>> {
        val uidOrPlaceholder = auth.currentUser?.uid ?: "unauthenticated"
        val safeProjectId = sanitizeDocumentId(projectId, "proj")
        val path = "users/$uidOrPlaceholder/projects/$safeProjectId/segments"
        return try {
            val uid = requireUserId()
            require(safeProjectId.isNotBlank()) { "Project ID không được để trống." }
            val snap = db.collection("users")
                .document(uid)
                .collection("projects")
                .document(safeProjectId)
                .collection("segments")
                .orderBy("indexNumber", Query.Direction.ASCENDING)
                .get()
                .await()
            val list = snap.toObjects(
                CloudSubtitleSegment::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
            )
            Result.success(list)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, path)
            Result.failure(e)
        }
    }

    suspend fun deleteCloudProject(projectId: String): Result<Unit> {
        val uidOrPlaceholder = auth.currentUser?.uid ?: "unauthenticated"
        val safeProjectId = sanitizeDocumentId(projectId, "proj")
        var path = "users/$uidOrPlaceholder/projects/$safeProjectId"
        return try {
            val uid = requireUserId()
            val projectRef = db.collection("users")
                .document(uid)
                .collection("projects")
                .document(safeProjectId)
            path = projectRef.path

            val segDocs = projectRef.collection("segments").get().await()
            val batch = db.batch()
            segDocs.documents.forEach { batch.delete(it.reference) }
            batch.delete(projectRef)
            batch.commit().await()

            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }
}
