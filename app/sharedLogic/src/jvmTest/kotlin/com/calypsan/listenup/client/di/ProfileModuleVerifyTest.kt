package com.calypsan.listenup.client.di

import com.calypsan.listenup.client.data.local.images.StoragePaths
import com.calypsan.listenup.client.data.profile.ProfileHome
import com.calypsan.listenup.client.data.profile.ProfileStoragePaths
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.io.files.Path
import org.koin.core.annotation.KoinExperimentalAPI
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.koin.test.verify.verify

/** Leaf verify for [profileModule]. [StoragePaths] is owned by the platform storage module. */
@OptIn(KoinExperimentalAPI::class)
class ProfileModuleVerifyTest :
    FunSpec({
        test("profileModule wires up against its declared external dependencies") {
            profileModule(ProfileHome.Original).verify(extraTypes = [StoragePaths::class])
        }

        test("the app opens the original home, and plain StoragePaths stays the device's folder") {
            val device =
                object : StoragePaths {
                    override val filesDir: Path = Path("/device")
                }
            val koin = koinApplication { modules(module { single<StoragePaths> { device } }, profileModule(ProfileHome.Original)) }.koin

            koin.get<ProfileHome>() shouldBe ProfileHome.Original
            koin.get<ProfileStoragePaths>().filesDir shouldBe Path("/device")
            koin.get<StoragePaths>() shouldBe device
        }
    })
