package com.calypsan.listenup.api

import com.calypsan.listenup.api.dto.profile.PinRecord
import com.calypsan.listenup.api.dto.profile.Profile
import com.calypsan.listenup.api.dto.profile.SetPinRequest
import com.calypsan.listenup.api.dto.profile.UpdateProfileRequest
import com.calypsan.listenup.api.result.AppResult
import kotlinx.rpc.annotations.Rpc

/**
 * The caller's own profile. Every method is scoped to the authenticated principal; there is no
 * cross-user read here. The avatar binary (upload + serve) lives on REST routes, not this service.
 */
@Rpc
interface ProfileService {
    suspend fun updateMyProfile(request: UpdateProfileRequest): AppResult<Profile>

    /** What is kept of the caller's PIN, or null when they have none. Goes to nobody else. */
    suspend fun getMyPin(): AppResult<PinRecord?>

    /**
     * Sets the caller's PIN, or changes it. A PIN opens a profile already on a device; it never signs anyone in.
     * Fails with [com.calypsan.listenup.api.error.ProfileError.WrongPassword] or
     * [com.calypsan.listenup.api.error.ProfileError.WrongPin] when the proof is wrong.
     */
    suspend fun setMyPin(request: SetPinRequest): AppResult<Unit>
}
