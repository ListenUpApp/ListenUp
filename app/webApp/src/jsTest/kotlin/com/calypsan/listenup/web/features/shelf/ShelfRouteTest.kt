package com.calypsan.listenup.web.features.shelf

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

/** The shelf URL grammar, testable without mounting anything. */
class ShelfRouteTest :
    FunSpec({

        test("the three shelf URLs each read as their own screen") {
            shelfRouteOf(["shelf", "new"]) shouldBe ShelfRoute.Create
            shelfRouteOf(["shelf", "s1"]) shouldBe ShelfRoute.Detail("s1")
            shelfRouteOf(["shelf", "s1", "edit"]) shouldBe ShelfRoute.Edit("s1")
        }

        test("/shelves is the reader's own list, and takes nothing after it") {
            shelfRouteOf(["shelves"]) shouldBe ShelfRoute.Mine
            shelfRouteOf(["shelves", "s1"]) shouldBe null
        }

        test("a shelf literally named new still resolves to the create form") {
            // Documented rather than defended: `new` is a reserved segment here. A shelf whose ID
            // were the string "new" would be unreachable — ids are server-minted, so this is a note
            // for whoever changes that, not a live hazard.
            shelfRouteOf(["shelf", "new"]) shouldBe ShelfRoute.Create
        }

        test("anything that is not a shelf URL is not a shelf route") {
            shelfRouteOf([]) shouldBe null
            shelfRouteOf(["library"]) shouldBe null
            shelfRouteOf(["shelf"]) shouldBe null
        }

        test("a malformed shelf URL falls through rather than opening an empty screen") {
            // A blank id would load a shelf that cannot exist and render its error; better to let
            // the shell say it does not know this URL.
            shelfRouteOf(["shelf", ""]) shouldBe null
            shelfRouteOf(["shelf", "s1", "banana"]) shouldBe null
            shelfRouteOf(["shelf", "s1", "edit", "extra"]) shouldBe null
        }
    })
