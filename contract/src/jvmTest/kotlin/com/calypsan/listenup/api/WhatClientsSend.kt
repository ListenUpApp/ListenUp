package com.calypsan.listenup.api

import kotlin.reflect.KClass
import kotlin.reflect.KType
import kotlin.reflect.full.declaredMemberFunctions
import kotlin.reflect.full.primaryConstructor
import kotlin.reflect.full.starProjectedType
import kotlin.reflect.full.valueParameters
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.descriptors.PolymorphicKind
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.descriptors.elementNames
import kotlinx.serialization.serializer

/**
 * Everything a client can send over RPC: each method with its parameters (`PushService.unregisterToken(token: String)`),
 * and each field (`ChapterInput.partTitle: String?`), enum value and sealed subtype its arguments can hold, however
 * deep. A type is the one on the wire, so a value class is what it wraps, and a set is a list.
 *
 * Read off the compiled services and their serializers, so nothing has to be kept in step by hand. An enum with a
 * serializer of its own passes for a plain string there, so its values come from the Kotlin type instead.
 *
 * Not seen: a meaning or a format that changes under the same name and type, two types that share a short name, and the
 * values of a field that is a `String` in Kotlin too, such as a notification's type. What goes over HTTP instead of RPC
 * is in the same record, compared with the server's routes by `NoRestSurfaceRegrowthRule`. That one knows the routes
 * only: a query parameter or a form field added to one of them is not seen, and an older server ignores it.
 */
internal fun whatClientsSend(): Set<String> =
    buildSet {
        val visited = mutableSetOf<String>()
        val visitedClasses = mutableSetOf<KClass<*>>()
        rpcServices().forEach { service ->
            service.declaredMemberFunctions.forEach { method ->
                val parameters = method.valueParameters
                val named =
                    parameters.joinToString { "${it.name.orEmpty()}: ${serializer(it.type).descriptor.wireType()}" }
                add("${service.simpleName.orEmpty()}.${method.name}($named)")
                parameters.forEach { parameter ->
                    addPartsOf(serializer(parameter.type).descriptor, visited)
                    addDisguisedEnumsIn(parameter.type, visitedClasses)
                }
            }
        }
    }

@OptIn(ExperimentalSerializationApi::class)
private fun MutableSet<String>.addPartsOf(
    type: SerialDescriptor,
    visited: MutableSet<String>,
) {
    if (type.isInline) return
    val parts = (0 until type.elementsCount).map { type.getElementName(it) to type.getElementDescriptor(it) }
    val names =
        when (type.kind) {
            StructureKind.CLASS -> parts.map { [name, part] -> "${type.shortName}.$name: ${part.wireType()}" }

            SerialKind.ENUM -> parts.map { [name] -> "${type.shortName}.$name" }

            // The second element holds one element per subtype, named as its `type` on the wire.
            PolymorphicKind.SEALED -> parts[1].second.elementNames.map { "${type.shortName}:${it.shortName()}" }

            is PrimitiveKind, is StructureKind, PolymorphicKind.OPEN, SerialKind.CONTEXTUAL -> []
        }
    addAll(names)
    val isNew = type.kind == StructureKind.LIST || type.kind == StructureKind.MAP || visited.add(type.serialName)
    if (isNew && type.kind != SerialKind.ENUM) parts.forEach { [_, part] -> addPartsOf(part, visited) }
}

/** What a value of this type is on the wire: `Int`, `String?`, `List<ChapterInput>`. */
@OptIn(ExperimentalSerializationApi::class)
private fun SerialDescriptor.wireType(): String {
    val type =
        when {
            isInline -> getElementDescriptor(0).wireType().removeSuffix("?")
            kind == StructureKind.LIST -> "List<${getElementDescriptor(0).wireType()}>"
            kind == StructureKind.MAP -> "Map<${getElementDescriptor(0).wireType()}, ${getElementDescriptor(1).wireType()}>"
            kind is PrimitiveKind -> kind.toString().lowercase().replaceFirstChar(Char::uppercase)
            else -> shortName
        }
    return if (isNullable || (isInline && getElementDescriptor(0).isNullable)) "$type?" else type
}

/** The values of each enum in [type], however deep, whose own serializer hides them from [addPartsOf]. */
@OptIn(ExperimentalSerializationApi::class)
private fun MutableSet<String>.addDisguisedEnumsIn(
    type: KType,
    visited: MutableSet<KClass<*>>,
) {
    type.arguments.mapNotNull { it.type }.forEach { addDisguisedEnumsIn(it, visited) }
    val kotlinClass = type.classifier as? KClass<*> ?: return
    if (!kotlinClass.qualifiedName.orEmpty().startsWith(OWN_PACKAGE) || !visited.add(kotlinClass)) return
    val constants = kotlinClass.java.enumConstants
    if (constants != null) {
        if (serializer(type).descriptor.kind != SerialKind.ENUM) {
            val name = kotlinClass.qualifiedName.orEmpty().shortName()
            constants.forEach { add("$name.${(it as Enum<*>).name}") }
        }
        return
    }
    kotlinClass.sealedSubclasses.forEach { addDisguisedEnumsIn(it.starProjectedType, visited) }
    kotlinClass.primaryConstructor
        ?.valueParameters
        .orEmpty()
        .forEach { addDisguisedEnumsIn(it.type, visited) }
}

private const val OWN_PACKAGE = "com.calypsan.listenup."

private val SerialDescriptor.shortName: String get() = serialName.shortName()

/** `com.calypsan.listenup.api.dto.X.Y?` as `X.Y`; a name without a package stays as it is. */
private fun String.shortName(): String = removeSuffix("?").replace(Regex("^([a-z][A-Za-z0-9]*\\.)+(?=[A-Z])"), "")
