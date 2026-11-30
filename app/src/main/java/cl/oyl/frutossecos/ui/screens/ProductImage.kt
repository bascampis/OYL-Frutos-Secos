
package cl.oyl.frutossecos.ui.screens

import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import coil.compose.AsyncImage

@Composable
fun ProductImage(
    productId: String,
    imageUrl: String?,
    description: String,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop
) {
    // Imagen predeterminada de Android
    val fallback = painterResource(
        id = productImage(productId)
    )

    // Dirección de la fotografía en Spring Boot
    val backendUrl = remember(productId) {
        "http://10.0.2.2:8081/api/products/${Uri.encode(productId)}/photo"
    }

    // Primero intentamos obtener la fotografía del backend
    var useBackend by remember(productId, imageUrl) {
        mutableStateOf(true)
    }

    val source = if (useBackend) backendUrl else imageUrl

    if (source.isNullOrBlank()) {

        Image(
            painter = fallback,
            contentDescription = description,
            modifier = modifier,
            contentScale = contentScale
        )

    } else {

        AsyncImage(
            model = source,
            contentDescription = description,
            modifier = modifier,
            contentScale = contentScale,
            placeholder = fallback,
            error = fallback,
            onError = {
                // Si el backend no tiene fotografía,
                // intentamos utilizar la imagen anterior
                if (useBackend) {
                    useBackend = false
                }
            }
        )
    }
}
