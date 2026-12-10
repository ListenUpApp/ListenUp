package com.calypsan.listenup.gradle

import java.io.File

/** Result of one patch transform: the rewritten source and how many declarations it touched. */
data class PatchOutcome(
    val content: String,
    val count: Int,
)

/**
 * Pure, Gradle-free post-processor for Swift Export's generated output. Mirrors
 * [LocalizationGenerator]: the transforms are deterministic `String -> String` functions so they
 * are unit-testable; a thin file-walking wrapper ([patchPackage]) does the I/O.
 *
 * The native iOS app consumes the shared Kotlin core through Swift Export. As of Kotlin 2.5.0 its
 * output compiles as generated; what it isn't yet is idiomatic: types stay nested under
 * `ExportedKotlinPackages`, sealed subtypes keep mangled names, and enum cases keep Kotlin's
 * `SCREAMING_SNAKE`. Each transform here gives Swift callers the idiomatic shape and is removable
 * when Swift Export emits it itself (each `fun`'s doc says what it stands in for). The transforms are behavior-preserving rewrites
 * — golden-fixture tests pin the output byte-for-byte — except that they return a match count so
 * the build can assert loudly when a tool bump shifts the generated shape and a regex matches zero.
 */
object SwiftExportSourcePatcher {
    private const val FLAT_TYPEALIAS_MARKER = "// --- swift-export flat typealias layer (generated) ---"
    private const val SEALED_ALIAS_MARKER = "// --- swift-export sealed subtype aliases (generated) ---"

    /** Lines of [content] without the empty element a trailing newline would leave. */
    private fun linesOf(content: String): List<String> =
        content.lines().let { if (it.isNotEmpty() && it.last().isEmpty()) it.dropLast(1) else it }

    /**
     * `{` minus `}` on one line — the brace arithmetic every block walk below is built on. Braces inside
     * a double-quoted string literal (honouring `\"`) and after a `//` comment marker do not count;
     * multi-line strings and block comments are not tracked.
     */
    private fun braceDelta(line: String): Int {
        var delta = 0
        var inString = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                inString && c == '\\' -> i++
                c == '"' -> inString = !inString
                inString -> Unit
                c == '/' && line.startsWith("//", i) -> return delta
                c == '{' -> delta++
                c == '}' -> delta--
            }
            i++
        }
        return delta
    }

    /**
     * Flat top-level typealiases for nested `ExportedKotlinPackages` types, appended onto the
     * generated `Shared.swift`. `rootPackage` does NOT flatten type names in Kotlin 2.5.0 (it only adds package aliases) — every
     * exported type is nested as `ExportedKotlinPackages.com.calypsan.listenup.<pkg>.<Type>`, so
     * `import Shared; Book` can't resolve. To give callers flat names, append a
     * top-level `public typealias` for every exported type. Idempotent via a marker. Name
     * collisions across packages resolve to the `client.domain.model` (then any `client.domain`)
     * variant; remaining ambiguous names are skipped and stay qualified. Underscore-prefixed names
     * (Swift Export's `__<Name>` sealed marker protocols, public since Kotlin 2.4.20) are skipped too.
     *
     * @param sharedContent the `Shared.swift` contents the aliases are appended to.
     * @param sourceContents the `Shared.swift` + `ListenupContract.swift` contents to harvest types
     *   from (both modules' types are in scope on `Shared.swift`).
     * @return the rewritten `Shared.swift` and the number of aliases emitted.
     */
    fun appendFlatTypealiases(
        sharedContent: String,
        sourceContents: List<String>,
    ): PatchOutcome {
        if (sharedContent.contains(FLAT_TYPEALIAS_MARKER)) return PatchOutcome(sharedContent, 0)
        val builder = StringBuilder("\n$FLAT_TYPEALIAS_MARKER\n")
        var count = 0
        for ((name, docsByNamespace) in packageLevelTypes(sourceContents).toSortedMap()) {
            // `Companion` is every class's nested object; a leading underscore marks generator
            // plumbing (Kotlin 2.4.20's `public protocol __<Name>` sealed markers). Neither is API.
            if (name == "Companion" || name.startsWith("_")) continue
            val namespace = preferredNamespace(docsByNamespace.keys) ?: continue
            docsByNamespace.getValue(namespace).forEach { builder.append(it).append('\n') }
            builder.append("public typealias $name = ExportedKotlinPackages.$namespace.$name\n")
            count++
        }
        return PatchOutcome(sharedContent + builder.toString(), count)
    }

    private val extensionRe = Regex("""^extension ExportedKotlinPackages\.([A-Za-z0-9_.]+?)(?:\s+where\b.*)?\s*\{""")
    private val typeRe =
        Regex("""^\s+public (?:final class|class|enum|protocol|struct|actor) ([A-Za-z_][A-Za-z0-9_]*)""")

    /**
     * A name declared in one package resolves to it. One declared in several resolves to the
     * `client.domain.model` package, then any `client.domain` one; anything still ambiguous is null
     * and stays qualified.
     */
    private fun preferredNamespace(namespaces: Set<String>): String? =
        if (namespaces.size == 1) {
            namespaces.first()
        } else {
            // Sorted so that two namespaces at the same preference level resolve by rule, not hash order.
            val ordered = namespaces.sorted()
            ordered.firstOrNull { it.contains(".client.domain.model") }
                ?: ordered.firstOrNull { it.contains(".client.domain") }
        }

    /**
     * The type names [appendFlatTypealiases] leaves without a flat alias because several packages
     * declare them and none is preferred, sorted. They stay reachable by their qualified name.
     */
    internal fun ambiguousFlatNames(sourceContents: List<String>): List<String> =
        packageLevelTypes(sourceContents)
            .filter { (name, docsByNamespace) ->
                name != "Companion" && !name.startsWith("_") && preferredNamespace(docsByNamespace.keys) == null
            }.keys
            .sorted()

    /**
     * Type name -> every package it is declared DIRECTLY in -> the doc comment above that declaration.
     * Only depth 1 of a package extension counts — a sealed subtype or any other type nested inside a
     * parent type (depth > 1) would get a flat path that is wrong.
     */
    private fun packageLevelTypes(sourceContents: List<String>): Map<String, Map<String, List<String>>> {
        val docsByNamespaceByName = HashMap<String, MutableMap<String, List<String>>>()
        for (fileContent in sourceContents) {
            var packageNamespace: String? = null
            var depth = 0
            val doc = DocCollector()
            for (line in fileContent.lineSequence()) {
                val namespace = packageNamespace
                if (namespace == null) {
                    packageNamespace = packageExtension(line)?.also { depth = braceDelta(line) }
                    continue
                }
                if (depth == 1) {
                    val type = typeRe.find(line)
                    if (type != null) {
                        docsByNamespaceByName.getOrPut(type.groupValues[1]) { HashMap() }[namespace] = doc.lines
                    }
                    doc.observe(line)
                }
                depth += braceDelta(line)
                if (depth <= 0) packageNamespace = null
            }
        }
        return docsByNamespaceByName
    }

    /**
     * The `///` comment that ends on the line before the current one: Swift Export carries a
     * declaration's KDoc over this way, so an alias can carry it too. Attributes between the comment
     * and its declaration keep it; any other line ends it.
     */
    private class DocCollector {
        var lines: List<String> = emptyList()
            private set
        private var pending = mutableListOf<String>()

        fun observe(line: String) {
            val trimmed = line.trimStart()
            when {
                trimmed.startsWith("///") -> pending += trimmed
                trimmed.startsWith("@") -> Unit
                else -> pending = mutableListOf()
            }
            lines = pending.toList()
        }
    }

    /**
     * The package path an `extension ExportedKotlinPackages.<path> {` line opens, or null for any
     * other line — including a type/conformance extension, whose last segment is Capitalized where a
     * package's is lowercase.
     */
    private fun packageExtension(line: String): String? {
        val path = extensionRe.find(line)?.groupValues?.get(1) ?: return null
        return path.takeIf { it.substringAfterLast('.').first().isLowerCase() }
    }

    /** A sealed parent type harvested from the generated Swift: its package [path] and [name]. */
    internal data class SealedParent(
        val path: String,
        val name: String,
    )

    // A sealed subtype: `public final class <Class>: KotlinRuntime.KotlinBase,
    // ExportedKotlinPackages.<path>.<Parent>, ExportedKotlinPackages.<path>._<Parent> {`
    private val subtypeRe =
        Regex(
            """^public final class (_ExportedKotlinPackages_\w+): KotlinRuntime\.KotlinBase, """ +
                """ExportedKotlinPackages\.([\w.]+)\.(\w+), ExportedKotlinPackages\.[\w.]+\.__\3\b""",
        )

    /**
     * Harvest every sealed parent and its subtypes from the generated Swift, keyed by
     * [SealedParent]. [appendSealedSubtypeAliases] emits one flat alias per harvested subtype.
     */
    internal fun harvestSealedSubtypes(
        sourceContents: List<String>,
    ): LinkedHashMap<SealedParent, MutableList<SealedSubtype>> {
        val sealedTypes = LinkedHashMap<SealedParent, MutableList<SealedSubtype>>()
        for (fileContent in sourceContents) {
            val doc = DocCollector()
            for (line in fileContent.lineSequence()) {
                val m = subtypeRe.find(line)
                if (m != null) {
                    val (className, path, parent) = m.destructured
                    val subtype = className.substringAfterLast("_${parent}_")
                    if (subtype.isNotBlank() && subtype != className) {
                        sealedTypes.getOrPut(SealedParent(path, parent)) { mutableListOf() } +=
                            SealedSubtype(subtype, className, doc.lines)
                    }
                }
                doc.observe(line)
            }
        }
        return sealedTypes
    }

    /** One harvested sealed subtype: its short [name], the generated [className], and its [doc] comment. */
    internal data class SealedSubtype(
        val name: String,
        val className: String,
        val doc: List<String>,
    )

    /**
     * Flat aliases for sealed subtypes, appended onto the generated `Shared.swift`:
     * `public typealias <Parent><Subtype> = _ExportedKotlinPackages_<path>_<Parent>_<Subtype>` for
     * every subtype class the harvest finds, so Swift names `AdminInboxUiStateReady` instead of the
     * mangled class. Idempotent via a marker.
     *
     * Exhaustive switching needs nothing from this pass: Kotlin 2.4.20's Swift Export emits
     * `sealedType()` natively, returning an enum that is exhaustive by construction (a dropped
     * subtype is a Swift compile error, never a runtime fallthrough).
     *
     * @param sharedContent the `Shared.swift` contents the aliases are appended to.
     * @param sourceContents the `Shared.swift` + `ListenupContract.swift` contents to harvest
     *   subtypes from.
     * @return the rewritten `Shared.swift` and `count` = number of sealed parents aliased.
     */
    fun appendSealedSubtypeAliases(
        sharedContent: String,
        sourceContents: List<String>,
    ): PatchOutcome {
        if (sharedContent.contains(SEALED_ALIAS_MARKER)) return PatchOutcome(sharedContent, 0)
        val sealedTypes = harvestSealedSubtypes(sourceContents)
        if (sealedTypes.isEmpty()) return PatchOutcome(sharedContent, 0)
        val builder = StringBuilder("\n$SEALED_ALIAS_MARKER\n")
        val emittedAlias = HashSet<String>()
        for ((parent, subtypes) in sealedTypes) {
            for (subtype in subtypes) {
                val alias = "${parent.name}${subtype.name}"
                if (emittedAlias.add(alias)) {
                    subtype.doc.forEach { builder.append(it).append('\n') }
                    builder.append("public typealias $alias = ${subtype.className}\n")
                }
            }
        }
        return PatchOutcome(sharedContent + builder.toString(), sealedTypes.size)
    }

    /**
     * `SCREAMING_SNAKE` generated enum cases -> camelCase for one generated `.swift` file. Swift
     * export emits Kotlin enum entries with their raw `SCREAMING_SNAKE` names (`.SYSTEM`,
     * `.FIRST_NAME`), which is jarring in Swift. Rewrite the generated case identifiers to camelCase
     * (`.system`, `.firstName`) so call sites read idiomatically. Only the `case X` declarations and
     * `.X` case references inside the enum are touched — the `"X"` string literals in the generated
     * `description`/`init?(_:)` (which round-trip the Kotlin name on the wire) and the `com_…_X()` C
     * bridge functions are left exactly as-is, so behavior is identical. Scoped per enum: only `.X`
     * where `X` is a declared case of that same enum is rewritten. Idempotent (already-camelCased
     * cases don't match the `SCREAMING_SNAKE` shape).
     *
     * @return the rewritten file and `count` = 1 if the file changed, else 0.
     */
    fun camelCaseEnumCases(content: String): PatchOutcome {
        val lines = linesOf(content)
        val out = ArrayList<String>(lines.size)
        val caseMap = HashMap<String, String>()
        var changed = false
        // The brace depth the current enum opened at; -1 while outside any enum.
        var enumDepth = -1
        var depth = 0
        for (line in lines) {
            val rewritten = if (enumDepth < 0) line else camelCaseEnumLine(line, caseMap)
            if (rewritten != line) changed = true
            if (enumDepth < 0 && enumStart.containsMatchIn(line)) {
                enumDepth = depth
                caseMap.clear()
            }
            out.add(rewritten)
            depth += braceDelta(line)
            if (enumDepth >= 0 && depth <= enumDepth) enumDepth = -1
        }
        return if (changed) {
            PatchOutcome(out.joinToString("\n") + "\n", 1)
        } else {
            PatchOutcome(content, 0)
        }
    }

    private val enumStart = Regex("""^(\s*)public enum (\w+):""")
    private val caseDecl = Regex("""^(\s*)case ([A-Z][A-Z0-9_]+)\s*$""")

    /**
     * One line inside an enum body: a `SCREAMING_SNAKE` case declaration becomes camelCase (and is
     * remembered in [caseMap]); any other line has every `.CASE` reference to a remembered case
     * rewritten. Anything else comes back untouched.
     */
    private fun camelCaseEnumLine(
        line: String,
        caseMap: MutableMap<String, String>,
    ): String {
        val decl = caseDecl.matchEntire(line)
        if (decl != null) {
            val raw = decl.groupValues[2]
            val camel = toCamel(raw)
            if (camel == raw) return line
            caseMap[raw] = camel
            return "${decl.groupValues[1]}case $camel"
        }
        var rewritten = line
        for ((raw, camel) in caseMap) {
            if (rewritten.contains(".$raw")) rewritten = rewritten.replace(Regex("""\.$raw\b"""), ".$camel")
        }
        return rewritten
    }

    /**
     * The enums in [content] that declare a `NONE` case (or, once the camelCase pass has run, `none`).
     * Information for the build log, not a gate: see [toCamel] for why it matters.
     */
    internal fun enumsWithNoneCase(content: String): List<String> {
        val found = ArrayList<String>()
        var enumName: String? = null
        var enumDepth = -1
        var depth = 0
        for (line in linesOf(content)) {
            val start = if (enumName == null) enumStart.find(line) else null
            if (start != null) {
                enumName = start.groupValues[2]
                enumDepth = depth
            } else if (enumName != null && noneCaseDecl.matches(line)) {
                found.add(enumName)
            }
            depth += braceDelta(line)
            if (enumName != null && depth <= enumDepth) enumName = null
        }
        return found
    }

    private val noneCaseDecl = Regex("""^\s*case (?:NONE|none)\s*$""")

    /**
     * SCREAMING_SNAKE -> camelCase. `NONE` becomes `none`, which is deliberately not back-ticked: iOS
     * reads `OrganizeSeriesPrefix.none`. On an optional value `.none` means `Optional.none`, so a bridged
     * enum with a `NONE` case must never be switched over as an optional from Swift.
     */
    private fun toCamel(name: String): String {
        val camel =
            name
                .split("_")
                .mapIndexed { i, part ->
                    if (i == 0) part.lowercase() else part.lowercase().replaceFirstChar { it.uppercase() }
                }.joinToString("")
        return if (camel in swiftKeywords) "`$camel`" else camel
    }

    /**
     * Walks a generated SPM package dir, applies every transform to the right files, returns
     * per-pass counts keyed `camelCase` / `flatTypealias` / `sealedAlias`, plus the
     * informational `noneCaseEnums` and `ambiguousFlatNames` counts the build logs. The only
     * File-touching code; mirrors [LocalizationArtifacts]'s role around [LocalizationGenerator].
     *
     * Order matches the original `doLast`: the per-file pass first (`camelCase`), then
     * the Shared.swift-append passes (`flatTypealias`, `sealedAlias`). A missing root yields
     * all-zero counts (the original returned 0 from each transform).
     */
    fun patchPackage(root: File): Map<String, Int> {
        if (!root.exists()) {
            return mapOf(
                "camelCase" to 0,
                "flatTypealias" to 0,
                "sealedAlias" to 0,
                "noneCaseEnums" to 0,
                "ambiguousFlatNames" to 0,
            )
        }

        var camelCaseCount = 0
        var noneCaseEnumCount = 0
        for (file in moduleSourceFiles(root)) {
            noneCaseEnumCount += enumsWithNoneCase(file.readText()).size
            val outcome = camelCaseEnumCases(file.readText())
            if (outcome.count > 0) {
                file.writeText(outcome.content)
                camelCaseCount++
            }
        }

        val sharedFile = sharedSwiftFile(root)
        val sourceContents = moduleSourceFiles(root).map { it.readText() }

        val flatTypealiasCount: Int
        if (sharedFile != null) {
            val outcome = appendFlatTypealiases(sharedFile.readText(), sourceContents)
            if (outcome.content != sharedFile.readText()) sharedFile.writeText(outcome.content)
            flatTypealiasCount = outcome.count
        } else {
            flatTypealiasCount = 0
        }

        val sealedAliasCount: Int
        if (sharedFile != null) {
            // Re-read source contents: the flat-typealias pass mutated Shared.swift above.
            val sealedSources = moduleSourceFiles(root).map { it.readText() }
            val outcome = appendSealedSubtypeAliases(sharedFile.readText(), sealedSources)
            if (outcome.content != sharedFile.readText()) sharedFile.writeText(outcome.content)
            sealedAliasCount = outcome.count
        } else {
            sealedAliasCount = 0
        }

        return mapOf(
            "camelCase" to camelCaseCount,
            "flatTypealias" to flatTypealiasCount,
            "sealedAlias" to sealedAliasCount,
            "noneCaseEnums" to noneCaseEnumCount,
            "ambiguousFlatNames" to ambiguousFlatNames(sourceContents).size,
        )
    }

    /** The generated `Shared/Shared.swift`, or null if the package hasn't generated it. */
    private fun sharedSwiftFile(root: File): File? =
        root.walkTopDown().firstOrNull { it.name == "Shared.swift" && it.parentFile.name == "Shared" }

    /**
     * The `Shared.swift` + `ListenupContract.swift` module roots the harvest passes read. Both must exist:
     * a module that silently went missing (Kotlin 2.5.0 renamed `:contract`'s Swift module) would leave
     * its types without aliases while the build stayed green.
     */
    private fun moduleSourceFiles(root: File): List<File> =
        listOf("Shared", "ListenupContract").map { module ->
            root.walkTopDown().firstOrNull { it.name == "$module.swift" && it.parentFile.name == module }
                ?: error(
                    "Swift Export patcher: no $module/$module.swift under $root. The Swift module was renamed or not exported.",
                )
        }
}
