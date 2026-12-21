package com.calypsan.listenup.client.data.sync.testing

import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase

/** The harness signs `u1` in without an account; followers are counted among accounts. */
internal fun ClientEngineScope.seedReaderOnServer() {
    val _ =
        ListenUpDatabase(serverDriver).usersQueries.insert(
            id = "u1",
            email = "u1@example.com",
            email_normalized = "u1@example.com",
            password_hash = "phc",
            role = "ROOT",
            display_name = "u1",
            status = "ACTIVE",
            created_at = 1L,
            updated_at = 1L,
            last_login_at = null,
            can_edit = 1L,
            approved_by = null,
            approved_at = null,
            deleted_at = null,
            invited_by = null,
            tagline = null,
            avatar_type = "auto",
            timezone = "UTC",
        )
}
