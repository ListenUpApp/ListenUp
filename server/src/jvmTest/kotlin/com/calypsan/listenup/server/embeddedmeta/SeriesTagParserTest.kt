package com.calypsan.listenup.server.embeddedmeta

import com.calypsan.listenup.domain.embeddedmeta.SeriesEntry
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class SeriesTagParserTest :
    FunSpec({
        context("zipSeries") {
            test("null or blank name yields empty") {
                SeriesTagParser.zipSeries(null, "1") shouldBe []
                SeriesTagParser.zipSeries("  ", "1") shouldBe []
            }
            test("single series, no semicolons") {
                SeriesTagParser.zipSeries("Cosmere", "3") shouldBe [SeriesEntry("Cosmere", "3")]
                SeriesTagParser.zipSeries("Cosmere", null) shouldBe [SeriesEntry("Cosmere", null)]
            }
            test("semicolon name + part with equal counts zips") {
                SeriesTagParser.zipSeries("Cosmere;Stormlight", "3;4") shouldBe
                    [SeriesEntry("Cosmere", "3"), SeriesEntry("Stormlight", "4")]
            }
            test("count mismatch falls back to a single series (the whole raw name)") {
                SeriesTagParser.zipSeries("Cosmere;Stormlight", "3") shouldBe
                    [SeriesEntry("Cosmere;Stormlight", "3")]
            }
            test("semicolon name but no semicolon in part is a single series") {
                SeriesTagParser.zipSeries("A;B", null) shouldBe [SeriesEntry("A;B", null)]
            }
            test("trims and drops blank chunks") {
                SeriesTagParser.zipSeries("A; B ;", "1; 2 ;") shouldBe
                    [SeriesEntry("A", "1"), SeriesEntry("B", "2")]
            }
        }
        context("parsePacked") {
            test("packed name #seq pairs split on semicolons") {
                SeriesTagParser.parsePacked("Mistborn #1; Stormlight #4") shouldBe
                    [SeriesEntry("Mistborn", "1"), SeriesEntry("Stormlight", "4")]
            }
            test("no sequence marker yields name with null sequence") {
                SeriesTagParser.parsePacked("Solo Series") shouldBe [SeriesEntry("Solo Series", null)]
            }
            test("non-numeric sequence preserved") {
                SeriesTagParser.parsePacked("Wheel #1a") shouldBe [SeriesEntry("Wheel", "1a")]
            }
            test("blank input yields empty") {
                SeriesTagParser.parsePacked("   ") shouldBe []
            }
        }
    })
