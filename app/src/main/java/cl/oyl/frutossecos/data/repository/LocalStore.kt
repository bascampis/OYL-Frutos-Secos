package cl.oyl.frutossecos.data.repository

import androidx.room.withTransaction
import cl.oyl.frutossecos.data.local.LocalOrderEntity
import cl.oyl.frutossecos.data.local.OylDatabase
import cl.oyl.frutossecos.data.local.ProductEntity
import cl.oyl.frutossecos.data.model.*
import cl.oyl.frutossecos.data.remote.ApiException
import cl.oyl.frutossecos.data.remote.RemoteRepository
import cl.oyl.frutossecos.data.remote.ServerUnavailableException
import com.google.gson.Gson

private const val SERVER_DOWN_MESSAGE =
    "No se pudo conectar con el servidor. Revisa que Spring Boot esté encendido."

object LocalStore {

    lateinit var repository: LocalStoreRepository
        private set

    fun initialize(
        database: OylDatabase,
        remote: RemoteRepository = RemoteRepository()
    ) {
        repository = LocalStoreRepository(database, remote)
    }
}

/**
 * Repositorio de la tienda: los microservicios son la única fuente de verdad y Room solo guarda una copia.
 * - Lecturas: se consulta el servidor y se actualiza Room; si no hay conexión, la operación falla
 *   con [ServerUnavailableException] (no se muestran datos de Room).
 * - Escrituras: se envían al servidor; si está apagado, la operación falla y no se guarda nada.
 * - Si el servidor rechaza la operación (stock insuficiente, datos inválidos), se muestra su mensaje.
 */
class LocalStoreRepository(
    private val database: OylDatabase,
    private val remote: RemoteRepository = RemoteRepository()
) {
    private val gson = Gson()

    // Evita esperar timeouts en llamadas seguidas cuando el servidor está apagado (ventana corta,
    // para que al levantar el backend la app responda de inmediato).
    private var downUntil = 0L
    private var nextCatalogSyncAt = 0L

    private suspend fun <T> remoteCall(block: suspend () -> Result<T>): Result<T> {
        if (System.currentTimeMillis() < downUntil) {
            return Result.failure(ServerUnavailableException(SERVER_DOWN_MESSAGE))
        }
        val result = block()
        if (result.exceptionOrNull() is ServerUnavailableException) {
            downUntil = System.currentTimeMillis() + 1_500
        }
        return result
    }

    /**
     * Convierte un fallo en el error que verá la pantalla: si no hay conexión se conserva
     * [ServerUnavailableException]; si el servidor rechazó la operación, se propaga su mensaje.
     * Devuelve null si la llamada fue exitosa.
     */
    private fun <T> Result<T>.rejectionOrNull(): Exception? {
        val failure = exceptionOrNull() ?: return null
        return if (failure is ServerUnavailableException) failure else IllegalArgumentException(failure.message)
    }

    private suspend fun syncProducts() {
        if (System.currentTimeMillis() < nextCatalogSyncAt) return
        val result = remoteCall { remote.products() }
        result.rejectionOrNull()?.let { throw it }
        val list = result.getOrThrow()
        nextCatalogSyncAt = System.currentTimeMillis() + 3_000
        catalog.saveProducts(list.map { it.toEntity() })
    }

    private val catalog
        get() = database.catalogDao()

    private val ordersDao
        get() = database.orderDao()

    suspend fun products(): List<LocalProduct> {
        syncProducts()

        // Los productos vienen del servidor (catalog-service ya los siembra con data.sql).
        return database.withTransaction {
            catalog.productList().map {
                it.toModel()
            }
        }
    }

    suspend fun saveProduct(
        value: ProductInputDto
    ): LocalProduct {
        require(
            value.id.isNotBlank() &&
                    value.name.isNotBlank()
        ) {
            "Identificador y nombre obligatorios."
        }

        require(
            value.category.isNotBlank() &&
                    value.description.isNotBlank() &&
                    value.presentation.isNotBlank()
        ) {
            "Completa categoría, descripción y presentación."
        }

        require(value.price > 0) {
            "El precio debe ser mayor que cero."
        }

        require(value.stock >= 0) {
            "El stock no puede ser negativo."
        }

        val imageUrl = value.imageUrl?.trim()?.takeIf { it.isNotEmpty() }
        imageUrl?.let {
            require(it.startsWith("https://")) {
                "La URL de la imagen debe comenzar con https://."
            }
        }

        // Primero el microservicio (crea o edita).
        val remoteResult = remoteCall { remote.saveProduct(value.copy(imageUrl = imageUrl)) }
        remoteResult.rejectionOrNull()?.let { throw it }
        val serverProduct = remoteResult.getOrNull()

        return database.withTransaction {
            val existing = catalog.getProduct(value.id)

            val saved = ProductEntity(
                id = value.id,
                name = value.name,
                category = value.category,
                description = value.description,
                presentation = value.presentation,
                price = value.price,
                // Editar los datos no reemplaza el stock actual.
                stock = serverProduct?.stock ?: existing?.stock ?: value.stock,
                active = value.active,
                imageUrl = imageUrl
            )

            catalog.saveProducts(listOf(saved))

            saved.toModel()
        }
    }

    suspend fun adjustStock(
        id: String,
        value: StockDeltaDto
    ): LocalProduct {
        val remoteResult = remoteCall { remote.adjustStock(id, value.delta) }
        remoteResult.rejectionOrNull()?.let { throw it }
        val serverProduct = remoteResult.getOrNull()

        return database.withTransaction {
            val product = catalog.getProduct(id)
                ?: error("Producto no encontrado.")

            val newStock = serverProduct?.stock?.toLong()
                ?: (product.stock.toLong() + value.delta.toLong())

            require(newStock in 0..Int.MAX_VALUE.toLong()) {
                "El movimiento produce un stock inválido."
            }

            val saved = product.copy(
                stock = newStock.toInt()
            )

            catalog.saveProducts(listOf(saved))

            saved.toModel()
        }
    }

    suspend fun order(
        request: LocalOrderRequest
    ): LocalOrder {
        require(request.clientAlias.isNotBlank()) {
            "Inicia sesión para comprar."
        }

        require(request.items.isNotEmpty()) {
            "El carrito está vacío."
        }

        val remoteResult = remoteCall { remote.placeOrder(request) }
        remoteResult.rejectionOrNull()?.let { throw it }

        // Sin conexión ya se lanzó el error arriba: un pedido solo existe si el servidor lo registró.
        return saveServerOrder(remoteResult.getOrThrow())
    }

    private suspend fun saveServerOrder(order: LocalOrder): LocalOrder {
        return database.withTransaction {
            order.lines.forEach { line ->
                catalog.getProduct(line.productId)?.let { product ->
                    catalog.saveProducts(
                        listOf(
                            product.copy(
                                stock = (product.stock - line.quantity).coerceAtLeast(0)
                            )
                        )
                    )
                }
            }

            ordersDao.save(order.toEntity())
            catalog.clearCart(order.clientAlias)

            order
        }
    }

    /** Elimina el producto en catalog-service y en Room. Requiere conexión con el servidor. */
    suspend fun deleteProduct(id: String) {
        val failure = remoteCall { remote.deleteProduct(id) }.exceptionOrNull()

        // 404: el servidor ya no lo tenía; basta con quitarlo de Room.
        if (failure != null && !(failure is ApiException && failure.code == 404)) {
            throw IllegalArgumentException(failure.message)
        }

        catalog.deleteProduct(id)
    }

    /** Cancela un pedido pendiente: el servidor repone el stock y aquí se quita de Room. */
    suspend fun cancelOrder(id: String) {
        val current = ordersDao.byId(id)?.toModel()
            ?: error("Pedido no encontrado.")

        require(current.status == "Pendiente de Validación") {
            "Solo se puede cancelar un pedido pendiente."
        }

        val failure = remoteCall { remote.cancelOrder(id) }.exceptionOrNull()
        // 404: el servidor ya no tenía el pedido; basta con quitarlo de Room. Sin conexión no se cancela.
        if (failure != null && !(failure is ApiException && failure.code == 404)) {
            throw if (failure is ServerUnavailableException) failure else IllegalArgumentException(failure.message)
        }

        database.withTransaction {
            current.lines.forEach { line ->
                catalog.getProduct(line.productId)?.let { product ->
                    catalog.saveProducts(
                        listOf(product.copy(stock = product.stock + line.quantity))
                    )
                }
            }

            ordersDao.delete(id)
        }
    }

    suspend fun allOrders(): List<LocalOrder> {
        val result = remoteCall { remote.allOrders() }
        result.rejectionOrNull()?.let { throw it }

        return result.getOrThrow().also { cacheOrders(it) }
    }

    suspend fun orders(alias: String): List<LocalOrder> {
        val result = remoteCall { remote.ordersOf(alias) }
        result.rejectionOrNull()?.let { throw it }

        return result.getOrThrow().also { cacheOrders(it) }
    }

    private suspend fun cacheOrders(list: List<LocalOrder>) {
        list.forEach { ordersDao.save(it.toEntity()) }
    }

    suspend fun setStatus(
        id: String,
        value: OrderStatusDto
    ): LocalOrder {
        val remoteResult = remoteCall { remote.setOrderStatus(id, value.status) }
        remoteResult.rejectionOrNull()?.let { throw it }

        // El servidor valida y aplica el cambio de estado; Room solo guarda la copia.
        val updated = remoteResult.getOrThrow()
        ordersDao.save(updated.toEntity())
        return updated
    }

    private fun ProductEntity.toModel(): LocalProduct {
        return LocalProduct(
            id = id,
            name = name,
            category = category,
            description = description,
            presentation = presentation,
            price = price,
            stock = stock,
            active = active,
            imageUrl = imageUrl
        )
    }

    private fun LocalProduct.toEntity(): ProductEntity {
        return ProductEntity(
            id = id,
            name = name,
            category = category,
            description = description.orEmpty(),
            presentation = presentation.orEmpty(),
            price = price,
            stock = stock,
            active = active,
            imageUrl = imageUrl
        )
    }

    private fun LocalOrder.toEntity(): LocalOrderEntity {
        return LocalOrderEntity(
            id = id,
            clientAlias = clientAlias,
            createdAt = createdAt,
            payload = gson.toJson(this)
        )
    }

    private fun LocalOrderEntity.toModel(): LocalOrder {
        return gson.fromJson(
            payload,
            LocalOrder::class.java
        )
    }
}