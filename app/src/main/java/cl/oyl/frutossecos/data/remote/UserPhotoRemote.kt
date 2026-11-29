package cl.oyl.frutossecos.data.remote

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.GET
import retrofit2.http.Multipart
import retrofit2.http.POST
import retrofit2.http.Part
import retrofit2.http.Path
import java.io.ByteArrayOutputStream
import java.io.IOException

private interface UserPhotoApi {
    @GET("api/users")
    suspend fun listUsers(): List<RemoteUser>

    @Multipart
    @POST("api/users/{id}/photo")
    suspend fun uploadPhoto(
        @Path("id") id: Long,
        @Part file: MultipartBody.Part
    ): Response<ResponseBody>

    @GET("api/users/{id}/photo")
    suspend fun downloadPhoto(@Path("id") id: Long): Response<ResponseBody>
}

/** Comunicación con user-service: la fuente de la foto es el backend. */
object UserPhotoRemote {
    private val api: UserPhotoApi by lazy {
        Retrofit.Builder()
            .baseUrl("http://${ApiConfig.HOST}:8083/")
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(UserPhotoApi::class.java)
    }

    private suspend fun findUserId(email: String): Long {
        return api.listUsers()
            .firstOrNull { it.email.equals(email.trim(), ignoreCase = true) }
            ?.id
            ?: throw IllegalStateException(
                "La cuenta de OYL no existe en user-service. Regístrala primero en el backend."
            )
    }

    suspend fun uploadPhoto(email: String, bitmap: Bitmap) = withContext(Dispatchers.IO) {
        val id = findUserId(email)
        val imageBytes = ByteArrayOutputStream().use { stream ->
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 85, stream)) {
                throw IOException("No fue posible preparar la imagen")
            }
            stream.toByteArray()
        }
        val body = imageBytes.toRequestBody("image/jpeg".toMediaType())
        val part = MultipartBody.Part.createFormData("file", "perfil.jpg", body)
        val response = api.uploadPhoto(id, part)
        if (!response.isSuccessful) {
            throw IOException("Error al guardar la foto: HTTP ${response.code()}")
        }
    }

    suspend fun downloadPhoto(email: String): Bitmap? = withContext(Dispatchers.IO) {
        val id = findUserId(email)
        val response = api.downloadPhoto(id)
        if (response.code() == 404) return@withContext null
        if (!response.isSuccessful) {
            throw IOException("Error al consultar la foto: HTTP ${response.code()}")
        }
        val bytes = response.body()?.use { it.bytes() } ?: return@withContext null
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }
}
