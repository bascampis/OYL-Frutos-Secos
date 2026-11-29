package cl.oyl.frutossecos.data.repository

import cl.oyl.frutossecos.data.local.*
import cl.oyl.frutossecos.data.remote.RegisterBody
import cl.oyl.frutossecos.data.remote.RemoteRepository
import cl.oyl.frutossecos.data.remote.RemoteUser
import cl.oyl.frutossecos.data.remote.ServerUnavailableException
import cl.oyl.frutossecos.domain.model.*

/** Autenticación contra user-service. Room solo guarda una copia del perfil (sin contraseñas). */
class LocalAuthRepository(
 private val dao: ClientDao,
 private val remote: RemoteRepository = RemoteRepository()
): AuthRepository {

 // Usuario devuelto por user-service. El cliente demo conserva el alias "cliente" que usa la app.
 private fun RemoteUser.toDemoUser(): DemoUser {
  val mail = email.trim().lowercase()
  return when {
   role == "ADMIN" -> DemoUser(mail, name, UserRole.ADMINISTRADOR)
   mail == "cliente@cliente.cl" -> DemoUser("cliente", name, UserRole.CLIENTE)
   else -> DemoUser(mail, name, UserRole.CLIENTE)
  }
 }

 override suspend fun signIn(role: UserRole, alias: String, password: String): DemoUser? {
  // user-service (Spring Boot) es la única fuente de verdad para iniciar sesión.
  val result = remote.login(alias.trim().lowercase(), password)
  val failure = result.exceptionOrNull()

  // Servidor apagado o inalcanzable: no se puede iniciar sesión (sin respaldo en Room ni cuentas demo).
  if (failure is ServerUnavailableException) throw failure

  // Credenciales inválidas (401) u otro rechazo del servidor.
  val remoteUser = result.getOrNull() ?: return null

  val user = remoteUser.toDemoUser()
  // Room solo guarda una copia del perfil (teléfono, dirección); nunca contraseñas.
  if (user.alias != "cliente" && user.alias != "admin@admin.cl" && dao.byAlias(user.alias) == null) {
   dao.add(ClientEntity(user.alias, user.displayName, remoteUser.email, remoteUser.phone.orEmpty(),
    remoteUser.address.orEmpty(), "", ""))
  }
  return user
 }
 suspend fun register(name: String, alias: String, email: String, phone: String, address: String, password: String): DemoUser {
  val key = alias.trim().lowercase()
  val mail = email.trim().lowercase()
  require(key !in listOf("cliente", "admin") && mail !in listOf("admin@admin.cl", "cliente@cliente.cl")) { "Ese correo no está disponible." }

  // Se registra en user-service. Si está apagado no se registra nada; si lo rechaza, se muestra su mensaje.
  val remoteResult = remote.register(RegisterBody(name.trim(), mail, phone.trim(), address.trim(), password))
  val failure = remoteResult.exceptionOrNull()
  if (failure is ServerUnavailableException) throw failure
  if (failure != null) throw IllegalArgumentException(failure.message)

  // Room solo guarda una copia del perfil; la contraseña vive únicamente en el servidor.
  if (dao.byAlias(key) == null) {
   dao.add(ClientEntity(key, name.trim(), mail, phone.trim(), address.trim(), "", ""))
  }
  return DemoUser(key, name.trim(), UserRole.CLIENTE)
 }

 // Perfil del cliente: lectura y edición de teléfono y dirección.
 suspend fun getProfile(alias: String): ClientEntity? = dao.byAlias(alias.trim().lowercase())

 suspend fun updateProfile(alias: String, name: String, phone: String, address: String) =
  dao.updateProfile(alias.trim().lowercase(), name.trim(), phone.trim(), address.trim())

 // El cliente demo no está en la tabla de clientes: se crea su fila (sin contraseña) la primera vez.
 suspend fun ensureProfile(alias: String, displayName: String) {
  val key = alias.trim().lowercase()
  if (dao.byAlias(key) != null) return
  val admin = key == "admin@admin.cl"
  dao.add(ClientEntity(key, displayName, key, if (admin) "+56912341234" else "", if (admin) "Santiago" else "", "", ""))
 }

 suspend fun updateContact(alias: String, name: String, email: String, phone: String) {
  val key = alias.trim().lowercase()
  val mail = email.trim().lowercase()
  require(mail == key || mail !in listOf("admin@admin.cl", "cliente@cliente.cl")) { "Ese correo no está disponible." }
  val other = dao.byEmail(mail)
  require(other == null || other.alias == key) { "Ese correo ya está registrado." }
  dao.updateContact(key, name.trim(), mail, phone.trim())
 }
}