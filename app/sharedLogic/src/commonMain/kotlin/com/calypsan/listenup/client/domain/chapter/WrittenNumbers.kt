package com.calypsan.listenup.client.domain.chapter

private const val UNITS = "one|two|three|four|five|six|seven|eight|nine"
private const val TEENS = "ten|eleven|twelve|thirteen|fourteen|fifteen|sixteen|seventeen|eighteen|nineteen"
private const val TENS = "twenty|thirty|forty|fifty|sixty|seventy|eighty|ninety"

/** Regex alternatives for an English number word from one to ninety-nine. Wrap them in a group. */
internal const val NUMBER_WORD = "(?:$TENS)(?:[- ](?:$UNITS))?|$TEENS|$UNITS"

/**
 * I to LXXXIX, for books that number eighty chapters the Roman way. The lookahead keeps it from matching nothing at
 * the start of another word.
 */
private const val ROMAN_NUMERAL = "(?=[ivxl])(?:xl|l?x{0,3})(?:ix|iv|v?i{0,3})"

/** A regex group for a number as chapter names write it: "14", "XIV" or "Fourteen". Follow it with what may come next. */
internal const val WRITTEN_NUMBER = """(?:[0-9]+|$ROMAN_NUMERAL|$NUMBER_WORD)"""
