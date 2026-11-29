package com.example.ui.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.aistudio.dubstudio.vmqxrt.model.SubtitleSegment
import com.example.R
import com.example.data.model.VideoProject
import com.example.data.remote.CloudProject
import com.example.data.remote.CloudSubtitleSegment
import com.example.data.remote.FirestoreProjectRepository
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface CloudUiState<out T> {
    data object Loading : CloudUiState<Nothing>
    data class Success<T>(val data: T) : CloudUiState<T>
    data class Error(val message: String) : CloudUiState<Nothing>
}

data class CloudActionState(
    val isBusy: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null
)

class CloudSyncViewModel(
    private val repository: FirestoreProjectRepository,
    private val currentUserId: String
) : ViewModel() {

    private val _actionState = MutableStateFlow(CloudActionState())
    val actionState: StateFlow<CloudActionState> = _actionState.asStateFlow()

    val projectsState: StateFlow<CloudUiState<List<CloudProject>>> =
        repository.observeProjects(currentUserId)
            .map<List<CloudProject>, CloudUiState<List<CloudProject>>> { CloudUiState.Success(it) }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val rootError = firestoreError ?: error
                Log.w(TAG, "Error observing cloud projects", rootError)
                emit(CloudUiState.Error(rootError.message ?: "Không thể tải danh sách dự án Cloud"))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = CloudUiState.Loading
            )

    init {
        viewModelScope.launch {
            repository.ensureUserProfile().onFailure { err ->
                Log.w(TAG, "User profile sync warning: ${err.message}", err)
            }
        }
    }

    fun syncProject(project: VideoProject, segments: List<SubtitleSegment>) {
        viewModelScope.launch {
            _actionState.update { it.copy(isBusy = true, statusMessage = null, errorMessage = null) }
            repository.syncProjectToCloud(project, segments)
                .onSuccess {
                    _actionState.update {
                        it.copy(
                            isBusy = false,
                            statusMessage = "Đã đồng bộ \"${project.title}\" (${segments.size} câu phụ đề) lên Cloud.",
                            errorMessage = null
                        )
                    }
                }
                .onFailure { err ->
                    _actionState.update {
                        it.copy(
                            isBusy = false,
                            statusMessage = null,
                            errorMessage = "Đồng bộ thất bại: ${err.localizedMessage ?: err.message ?: "Lỗi Firestore"}"
                        )
                    }
                }
        }
    }

    fun loadCloudSegments(
        project: CloudProject,
        onLoaded: (CloudProject, List<CloudSubtitleSegment>) -> Unit
    ) {
        viewModelScope.launch {
            _actionState.update { it.copy(isBusy = true, statusMessage = null, errorMessage = null) }
            repository.fetchProjectSegments(project.id)
                .onSuccess { segments ->
                    _actionState.update {
                        it.copy(
                            isBusy = false,
                            statusMessage = "Đã tải dự án \"${project.title}\" (${segments.size} phụ đề) từ Cloud.",
                            errorMessage = null
                        )
                    }
                    onLoaded(project, segments)
                }
                .onFailure { err ->
                    _actionState.update {
                        it.copy(
                            isBusy = false,
                            statusMessage = null,
                            errorMessage = "Không thể tải phụ đề Cloud: ${err.localizedMessage ?: err.message ?: "Lỗi Firestore"}"
                        )
                    }
                }
        }
    }

    fun deleteCloudProject(project: CloudProject) {
        viewModelScope.launch {
            _actionState.update { it.copy(isBusy = true, statusMessage = null, errorMessage = null) }
            repository.deleteCloudProject(project.id)
                .onSuccess {
                    _actionState.update {
                        it.copy(
                            isBusy = false,
                            statusMessage = "Đã xóa \"${project.title}\" khỏi Cloud Firestore.",
                            errorMessage = null
                        )
                    }
                }
                .onFailure { err ->
                    _actionState.update {
                        it.copy(
                            isBusy = false,
                            statusMessage = null,
                            errorMessage = "Xóa thất bại: ${err.localizedMessage ?: err.message ?: "Lỗi Firestore"}"
                        )
                    }
                }
        }
    }

    fun clearMessages() {
        _actionState.update { it.copy(statusMessage = null, errorMessage = null) }
    }

    companion object {
        private const val TAG = "CloudSyncVM"
        private const val STOP_TIMEOUT_MILLIS = 5000L

        fun factory(currentUserId: String): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                CloudSyncViewModel(
                    repository = FirestoreProjectRepository(db),
                    currentUserId = currentUserId
                )
            }
        }
    }
}
