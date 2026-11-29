package cl.oyl.frutossecos.data

import cl.oyl.frutossecos.data.local.ClientDao
import cl.oyl.frutossecos.data.remote.ApiException
import cl.oyl.frutossecos.data.remote.RemoteRepository
import cl.oyl.frutossecos.data.remote.RemoteUser
import cl.oyl.frutossecos.data.remote.ServerUnavailableException
import cl.oyl.frutossecos.data.repository.DemoAuthRepository
import cl.oyl.frutossecos.data.repository.LocalAuthRepository
import cl.oyl.frutossecos.domain.model.UserRole
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.just
import io.mockk.mockk
import io.mockk.Runs
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test

class LocalAuthRepositoryTest {

    private val dao = mockk<ClientDao>()
    private val remote = mockk<RemoteRepository>()
    private val repo = LocalAuthRepository(dao, remote)
    private val demoPassword = DemoAuthRepository.DEMO_PASSWORD

    private fun remoteUser(email: String, role: String, name: String = "Nombre") =
        RemoteUser(1, name, email, "+56912345678", "Calle 1", role)

    @Test fun remoteAdminBecomesAdministrator() = runTest {
        coEvery { remote.login("admin@admin.cl", demoPassword) } returns
            Result.success(remoteUser("admin@admin.cl", "ADMIN", "Administrador OYL"))
        val user = repo.signIn(UserRole.CLIENTE, "admin@admin.cl", demoPassword)
        assertEquals(UserRole.ADMINISTRADOR, user!!.role)
        assertEquals("admin@admin.cl", user.alias)
    }

    @Test fun remoteDemoClientKeepsTheClienteAlias() = runTest {
        coEvery { remote.login("cliente@cliente.cl", demoPassword) } returns
            Result.success(remoteUser("cliente@cliente.cl", "CLIENT", "Cliente Demo"))
        val user = repo.signIn(UserRole.CLIENTE, "cliente@cliente.cl", demoPassword)
        assertEquals("cliente", user!!.alias)
    }

    @Test fun remoteClientIsSavedLocallyTheFirstTime() = runTest {
        coEvery { remote.login("ana@correo.cl", "Clave1234") } returns
            Result.success(remoteUser("ana@correo.cl", "CLIENT", "Ana"))
        coEvery { dao.byAlias("ana@correo.cl") } returns null
        coEvery { dao.add(any()) } just Runs
        val user = repo.signIn(UserRole.CLIENTE, "Ana@Correo.cl", "Clave1234")
        assertEquals("ana@correo.cl", user!!.alias)
        coVerify(exactly = 1) { dao.add(any()) }
    }

    @Test fun serverDownBlocksSignInEvenForDemoAccounts() = runTest {
        coEvery { remote.login(any(), any()) } returns Result.failure(ServerUnavailableException("sin conexión"))
        try {
            repo.signIn(UserRole.ADMINISTRADOR, "admin@admin.cl", demoPassword)
            fail("Se esperaba un ServerUnavailableException")
        } catch (_: ServerUnavailableException) {
            // correcto: sin backend no se puede iniciar sesión
        }
        coVerify(exactly = 0) { dao.byAlias(any()) }
        coVerify(exactly = 0) { dao.byEmail(any()) }
    }

    @Test fun wrongCredentialsAreRejectedWhenServerAnswers401() = runTest {
        coEvery { remote.login(any(), any()) } returns Result.failure(ApiException(401, "Credenciales inválidas"))
        assertNull(repo.signIn(UserRole.CLIENTE, "nadie@correo.cl", "Clave1234"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun registerRejectsReservedEmails() = runTest {
        repo.register("Ana", "admin@admin.cl", "admin@admin.cl", "+56912345678", "", "Clave1234")
        Unit
    }

    @Test(expected = IllegalArgumentException::class)
    fun registerShowsTheServerRejectionForAlreadyRegisteredEmails() = runTest {
        coEvery { remote.register(any()) } returns Result.failure(ApiException(409, "Ese correo ya está registrado."))
        repo.register("Ana", "ana@correo.cl", "ana@correo.cl", "+56912345678", "", "Clave1234")
        Unit
    }

    @Test fun registerFailsAndSavesNothingWhenServerIsDown() = runTest {
        coEvery { remote.register(any()) } returns Result.failure(ServerUnavailableException("sin conexión"))
        try {
            repo.register("Ana", "ana@correo.cl", "ana@correo.cl", "+56912345678", "", "Clave1234")
            fail("Se esperaba un ServerUnavailableException")
        } catch (_: ServerUnavailableException) {
            // correcto: sin backend no se registra a nadie
        }
        coVerify(exactly = 0) { dao.add(any()) }
    }

    @Test fun registerKeepsOnlyAProfileCopyInRoomWhenServerAccepts() = runTest {
        coEvery { remote.register(any()) } returns Result.success(remoteUser("ana@correo.cl", "CLIENT", "Ana"))
        coEvery { dao.byAlias("ana@correo.cl") } returns null
        coEvery { dao.add(any()) } just Runs
        val user = repo.register("Ana", "ana@correo.cl", "ana@correo.cl", "+56912345678", "", "Clave1234")
        assertEquals("ana@correo.cl", user.alias)
        coVerify(exactly = 1) { dao.add(match { it.salt == "" && it.hash == "" }) }
    }
}
