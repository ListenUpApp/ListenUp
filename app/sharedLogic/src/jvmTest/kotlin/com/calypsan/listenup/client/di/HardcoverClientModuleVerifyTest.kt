package com.calypsan.listenup.client.di

import com.calypsan.listenup.client.data.remote.ApiClientFactory
import com.calypsan.listenup.client.domain.repository.ServerConfig
import io.kotest.core.spec.style.FunSpec
import org.koin.core.annotation.KoinExperimentalAPI
import org.koin.test.verify.verify

/**
 * Leaf verify for [hardcoverClientModule]. Per the architecture rubric every leaf Koin module is
 * covered by a `module.verify()` test. The whitelist enumerates dependencies the RPC channel
 * pulls in but other modules own:
 *
 *  - [ApiClientFactory] — owned by `networkModule`.
 *  - [ServerConfig] — owned by `settingsModule`.
 *
 * `verify()` reads constructors, and the repository is bound as an interface, which has none. So it does not check what
 * the repository itself is given; [hardcoverClientModule] lists that.
 */
@OptIn(KoinExperimentalAPI::class)
class HardcoverClientModuleVerifyTest :
    FunSpec({

        test("hardcoverClientModule wires up against its declared external dependencies") {
            hardcoverClientModule.verify(
                extraTypes =
                    [
                        ApiClientFactory::class,
                        ServerConfig::class,
                    ] + RPC_CHANNEL_INLINE_ARGUMENTS,
            )
        }
    })
