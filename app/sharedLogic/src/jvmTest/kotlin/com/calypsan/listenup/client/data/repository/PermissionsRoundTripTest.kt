package com.calypsan.listenup.client.data.repository

import app.cash.turbine.test
import com.calypsan.listenup.api.AuthServiceAuthed
import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.api.dto.auth.Permission
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.dto.auth.UserPermissions
import com.calypsan.listenup.client.data.remote.RpcChannel
import com.calypsan.listenup.client.data.remote.forTest
import com.calypsan.listenup.client.domain.model.toDomain
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import dev.mokkery.mock
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import com.calypsan.listenup.api.dto.auth.User as ContractUser

/**
 * Every permission this build knows, from what the server sends, through Room, to what a ViewModel is told. It walks
 * [Permission.known], so a permission added later fails here until each step carries it.
 */
class PermissionsRoundTripTest :
    FunSpec({
        Permission.known.forEach { permission ->
            test("a member's ${permission.name} reaches a ViewModel as the server set it, and follows it when it changes") {
                val db = createInMemoryTestDatabase()
                try {
                    runTest {
                        val users = UserRepositoryImpl(db.userDao(), RpcChannel.forTest(mock<AuthServiceAuthed>()))
                        val permissions = PermissionsRepositoryImpl(db.userDao())

                        users.saveUser(memberWith(permission, granted = false).toDomain())
                        permissions.observeCan(permission).test {
                            awaitItem() shouldBe false
                            users.saveUser(memberWith(permission, granted = true).toDomain())
                            awaitItem() shouldBe true
                            users.saveUser(memberWith(permission, granted = false).toDomain())
                            awaitItem() shouldBe false
                            cancelAndIgnoreRemainingEvents()
                        }
                    }
                } finally {
                    db.close()
                }
            }
        }
    })

/** A member as the server sends them, [permission] set and every other flag at its default. */
private fun memberWith(
    permission: Permission,
    granted: Boolean,
) = ContractUser(
    id = UserId("u1"),
    email = "u1@example.com",
    displayName = "U",
    createdAt = 0,
    permissions = contractJson.decodeFromString<UserPermissions>("""{"${permission.wireKey}":$granted}"""),
)
