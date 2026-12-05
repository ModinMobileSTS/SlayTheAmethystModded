package io.stamethyst.backend.mods

import kotlinx.serialization.json.Json
import org.objectweb.asm.Opcodes
import org.objectweb.asm.Type
import org.objectweb.asm.tree.AnnotationNode
import org.objectweb.asm.tree.ClassNode
import org.objectweb.asm.tree.MethodNode
import java.io.File
import java.nio.charset.StandardCharsets

data class AgentPatchPreflightResult(
    val valid: Boolean,
    val patchClassCount: Int,
    val patchAnnotationCount: Int,
    /** Classes carrying `@SpireInitializer`, the entry point of a non-patch (content/resource) mod. */
    val patchInitializerCount: Int,
    val issues: List<String>,
    val warnings: List<String>,
)

/** Bytecode-level ModTheSpire preflight for compiled AI patch classes. */
object AgentPatchPreflight {
    private const val MAX_ISSUES = 50
    private const val SPIRE_INITIALIZER = "Lcom/evacipated/cardcrawl/modthespire/lib/SpireInitializer;"
    private const val SPIRE_PATCH = "Lcom/evacipated/cardcrawl/modthespire/lib/SpirePatch;"
    private const val SPIRE_PATCH2 = "Lcom/evacipated/cardcrawl/modthespire/lib/SpirePatch2;"
    private const val SPIRE_PATCHES = "Lcom/evacipated/cardcrawl/modthespire/lib/SpirePatches;"
    private const val SPIRE_PATCHES2 = "Lcom/evacipated/cardcrawl/modthespire/lib/SpirePatches2;"
    private const val SPIRE_PREFIX_PATCH = "Lcom/evacipated/cardcrawl/modthespire/lib/SpirePrefixPatch;"
    private const val SPIRE_POSTFIX_PATCH = "Lcom/evacipated/cardcrawl/modthespire/lib/SpirePostfixPatch;"
    private const val SPIRE_INSERT_PATCH = "Lcom/evacipated/cardcrawl/modthespire/lib/SpireInsertPatch;"
    private const val SPIRE_INSTRUMENT_PATCH = "Lcom/evacipated/cardcrawl/modthespire/lib/SpireInstrumentPatch;"
    private const val SPIRE_RAW_PATCH = "Lcom/evacipated/cardcrawl/modthespire/lib/SpireRawPatch;"
    private const val SPIRE_RETURN = "com.evacipated.cardcrawl.modthespire.lib.SpireReturn"
    private const val BY_REF = "Lcom/evacipated/cardcrawl/modthespire/lib/ByRef;"
    private const val SPIRE_INSERT_LOCATOR = "com.evacipated.cardcrawl.modthespire.lib.SpireInsertLocator"
    private const val JAVASSIST_EXPR_EDITOR = "javassist.expr.ExprEditor"
    private const val JAVASSIST_CT_BEHAVIOR = "javassist.CtBehavior"
    private val TYPE_DECLARATION = Regex(
        """\b(?:class|interface|enum|record)\s+([A-Za-z_$][A-Za-z0-9_$]*)""",
    )
    private val PACKAGE_DECLARATION = Regex(
        """(?m)^\s*package\s+([A-Za-z_$][A-Za-z0-9_$.]*)\s*;""",
    )

    fun validate(
        patchRoot: File,
        classpath: List<File>,
    ): AgentPatchPreflightResult {
        val classFiles = patchRoot.walkTopDown()
            .filter { it.isFile && it.extension.equals("class", ignoreCase = true) }
            .sortedBy { it.absolutePath }
            .toList()
        val issues = ArrayList<String>()
        val warnings = ArrayList<String>()
        var annotationCount = 0
        var initializerCount = 0
        val lookup = TargetLookup(classpath + listOf(patchRoot))
        val declaredSourceTypes = declaredSourceTypes(patchRoot)

        validateResourcesAndLayout(patchRoot, issues, warnings)

        classFiles.forEach { classFile ->
            val node = runCatching { AgentPatchTargetInspector.readClassNode(classFile.readBytes()) }
                .getOrElse { error ->
                    issues += "${classFile.relativeTo(patchRoot)}: invalid class file (${error.message ?: "parse failed"})"
                    return@forEach
                }
            val specs = patchAnnotations(node)
            val initializer = specs.isEmpty() && isSpireInitializer(node)
            val className = classFile.relativeTo(patchRoot).invariantSeparatorsPath
                .removeSuffix(".class")
                .substringBefore('$')
                .replace('/', '.')
            // A class the current sources cannot produce is a leftover from an earlier build. A
            // stale patch or initializer class would be applied at runtime, so block packaging;
            // a stale helper only bloats the JAR, so warn.
            if (declaredSourceTypes.isNotEmpty() && className !in declaredSourceTypes) {
                val message = "${classFile.relativeTo(patchRoot).invariantSeparatorsPath}: no .java source " +
                    "in this patch workspace declares this class; run compile_agent_patch_source to drop " +
                    "the stale class"
                if (specs.isNotEmpty() || initializer) issues += message else warnings += message
            }
            annotationCount += specs.size
            if (initializer) {
                // A non-patch mod (content registration or resource pack) may register everything
                // through a single @SpireInitializer entry point instead of @SpirePatch hooks.
                initializerCount++
                validateInitializer(
                    node = node,
                    location = classFile.relativeTo(patchRoot).invariantSeparatorsPath,
                    issues = issues,
                    warnings = warnings,
                )
            }
            specs.forEach { spec ->
                validateSpec(
                    classFile = classFile,
                    patchRoot = patchRoot,
                    patchClassNode = node,
                    spec = spec,
                    lookup = lookup,
                    issues = issues,
                    warnings = warnings,
                )
            }
        }

        if (annotationCount == 0 && initializerCount == 0) {
            warnings += "No @SpirePatch or @SpireInitializer entry point found; packaging a resource or helper-only patch mod."
        }

        return AgentPatchPreflightResult(
            valid = issues.isEmpty(),
            patchClassCount = classFiles.size,
            patchAnnotationCount = annotationCount,
            patchInitializerCount = initializerCount,
            issues = issues.take(MAX_ISSUES),
            warnings = warnings.take(MAX_ISSUES),
        )
    }

    private fun isSpireInitializer(node: ClassNode): Boolean =
        (node.visibleAnnotations.orEmpty() + node.invisibleAnnotations.orEmpty())
            .any { it.desc == SPIRE_INITIALIZER }

    /**
     * Fully qualified names the Java sources in this patch workspace can produce.
     *
     * A `.class` file whose name no source declares is a leftover from an earlier build: the source
     * was renamed or deleted, but the class tree was never cleaned. The package is read from the
     * source's own `package` declaration, which is what decides the compiled directory. Comments and
     * literals are stripped first so a `class` word inside them cannot hide a stale class.
     */
    private fun declaredSourceTypes(patchRoot: File): Set<String> {
        val declared = LinkedHashSet<String>()
        AgentPatchSourceCompiler.collectSources(patchRoot).forEach { source ->
            val text = runCatching { source.readText() }.getOrNull() ?: return@forEach
            val code = stripJavaCommentsAndLiterals(text)
            val packageName = PACKAGE_DECLARATION.find(code)?.groupValues?.get(1).orEmpty()
            fun qualify(simpleName: String) =
                if (packageName.isEmpty()) simpleName else "$packageName.$simpleName"
            declared += qualify(source.nameWithoutExtension)
            TYPE_DECLARATION.findAll(code).forEach { declared += qualify(it.groupValues[1]) }
        }
        return declared
    }

    private fun stripJavaCommentsAndLiterals(source: String): String {
        val builder = StringBuilder(source.length)
        var index = 0
        while (index < source.length) {
            val current = source[index]
            val next = source.getOrNull(index + 1)
            when {
                current == '/' && next == '/' -> {
                    index = source.indexOf('\n', index).let { if (it < 0) source.length else it }
                }
                current == '/' && next == '*' -> {
                    val end = source.indexOf("*/", index + 2)
                    index = if (end < 0) source.length else end + 2
                }
                current == '"' -> index = skipQuoted(source, index, '"')
                current == '\'' -> index = skipQuoted(source, index, '\'')
                else -> {
                    builder.append(current)
                    index++
                }
            }
        }
        return builder.toString()
    }

    private fun skipQuoted(source: String, start: Int, quote: Char): Int {
        var index = start + 1
        while (index < source.length) {
            when (source[index]) {
                '\\' -> index += 2
                quote -> return index + 1
                else -> index++
            }
        }
        return source.length
    }

    /**
     * ModTheSpire reflects on each `@SpireInitializer` class and calls `initialize()` with no
     * arguments, so the hook must be a no-arg static `void` method. A missing or non-static method
     * makes ModTheSpire print a warning and silently skip the mod, so it is rejected here.
     */
    private fun validateInitializer(
        node: ClassNode,
        location: String,
        issues: MutableList<String>,
        warnings: MutableList<String>,
    ) {
        if (node.access and (org.objectweb.asm.Opcodes.ACC_INTERFACE or org.objectweb.asm.Opcodes.ACC_ANNOTATION) != 0) {
            issues += "$location: @SpireInitializer must be on a concrete class, not an interface or annotation"
            return
        }
        val initialize = node.methods.orEmpty().firstOrNull { it.name == "initialize" && it.desc == "()V" }
        if (initialize == null) {
            issues += "$location: @SpireInitializer requires a no-arg void initialize() method"
            return
        }
        if (initialize.access and org.objectweb.asm.Opcodes.ACC_STATIC == 0) {
            issues += "$location: @SpireInitializer initialize() must be static"
        }
        if (initialize.access and org.objectweb.asm.Opcodes.ACC_PUBLIC == 0) {
            warnings += "$location: @SpireInitializer initialize() is not public; ModTheSpire may not call it"
        }
    }

    private fun validateSpec(
        classFile: File,
        patchRoot: File,
        patchClassNode: ClassNode,
        spec: PatchSpec,
        lookup: TargetLookup,
        issues: MutableList<String>,
        warnings: MutableList<String>,
    ) {
        val location = classFile.relativeTo(patchRoot).invariantSeparatorsPath
        val targetClass = spec.targetClassName
        if (targetClass.isBlank()) {
            issues += "$location: patch annotation must set clz or cls."
            return
        }
        val targetNode = lookup.read(targetClass)
        if (targetNode == null) {
            issues += "$location: target class not found on the compile classpath: $targetClass"
            return
        }
        val member = AgentPatchTargetInspector.normalizeMemberName(spec.memberName)
        if (member == "<class>") return
        val candidates = targetNode.methods.orEmpty().filter { method ->
            when (member) {
                "<ctor>" -> method.name == "<init>"
                "<staticinit>" -> method.name == "<clinit>"
                else -> method.name == member
            }
        }
        if (candidates.isEmpty()) {
            issues += "$location: target member not found: $targetClass#$member"
            return
        }

        val typeInfo = resolveParameterTypes(spec)
        if (typeInfo.conflict) {
            issues += "$location: paramtypez and paramtypes disagree for $targetClass#$member"
            return
        }
        if (!typeInfo.explicit) {
            if (candidates.size > 1) {
                issues += "$location: $targetClass#$member has ${candidates.size} overloads; declare exact paramtypez or paramtypes"
            } else {
                warnings += "$location: $targetClass#$member has one overload but the patch does not record an explicit parameter signature"
            }
            return
        }

        val matching = candidates.filter { method ->
            val actual = org.objectweb.asm.Type.getArgumentTypes(method.desc)
                .map { it.className.replace('$', '.') }
            actual == typeInfo.types
        }
        when {
            matching.isEmpty() -> issues +=
                "$location: no target overload matches (${typeInfo.types.joinToString(", ")}) for $targetClass#$member"
            matching.size > 1 -> issues +=
                "$location: parameter signature is still ambiguous for $targetClass#$member"
        }
        if (matching.size == 1) {
            validateHookMethods(
                patchClassNode = patchClassNode,
                targetClassNode = targetNode,
                targetClass = targetClass,
                targetMethod = matching.single(),
                member = member,
                isPatch2 = spec.isPatch2,
                lookup = lookup,
                location = location,
                issues = issues,
                warnings = warnings,
            )
        }
    }

    private fun validateResourcesAndLayout(
        patchRoot: File,
        issues: MutableList<String>,
        warnings: MutableList<String>,
    ) {
        val sourcePrefix = "${AgentPatchSourceCompiler.PATCH_SOURCE_DIR}/"
        patchRoot.walkTopDown()
            .filter { it.isFile }
            .sortedBy { it.absolutePath }
            .forEach { file ->
                val relative = file.relativeTo(patchRoot).invariantSeparatorsPath
                if (relative == AgentPatchSourceCompiler.PATCH_SOURCE_DIR ||
                    relative.startsWith(sourcePrefix) ||
                    relative == AgentPatchSourceCompiler.COMPILE_STATE_FILE
                ) {
                    return@forEach
                }
                if (file.extension.equals("java", ignoreCase = true)) {
                    warnings += "$relative: .java source is outside src/ and would be packaged into the JAR; move it under src/"
                    return@forEach
                }
                if (file.extension.equals("json", ignoreCase = true)) {
                    val content = runCatching { file.readText(StandardCharsets.UTF_8) }.getOrElse { error ->
                        issues += "$relative: unreadable JSON file (${error.message ?: "read failed"})"
                        return@forEach
                    }
                    runCatching { Json.parseToJsonElement(content.removePrefix("\uFEFF")) }.onFailure { error ->
                        val detail = error.message.orEmpty().lineSequence().firstOrNull().orEmpty().take(240)
                        issues += "$relative: invalid JSON syntax ($detail)"
                    }
                }
            }
    }

    private fun validateHookMethods(
        patchClassNode: ClassNode,
        targetClassNode: ClassNode,
        targetClass: String,
        targetMethod: MethodNode,
        member: String,
        isPatch2: Boolean,
        lookup: TargetLookup,
        location: String,
        issues: MutableList<String>,
        warnings: MutableList<String>,
    ) {
        val hooks = patchClassNode.methods.orEmpty().flatMap { method ->
            val annotations = method.visibleAnnotations.orEmpty() + method.invisibleAnnotations.orEmpty()
            val annotatedKind = when {
                annotations.any { it.desc == SPIRE_PREFIX_PATCH } -> "prefix"
                annotations.any { it.desc == SPIRE_POSTFIX_PATCH } -> "postfix"
                method.name == "Prefix" -> "prefix"
                method.name == "Postfix" -> "postfix"
                else -> null
            }
            annotatedKind?.let { listOf(HookMethod(it, method)) }.orEmpty()
        }
        val advancedHooks = patchClassNode.methods.orEmpty().mapNotNull { method ->
            val annotations = method.visibleAnnotations.orEmpty() + method.invisibleAnnotations.orEmpty()
            val kind = when {
                annotations.any { it.desc == SPIRE_INSERT_PATCH } -> "insert"
                annotations.any { it.desc == SPIRE_INSTRUMENT_PATCH } -> "instrument"
                annotations.any { it.desc == SPIRE_RAW_PATCH } -> "raw"
                else -> null
            }
            kind?.let { HookMethod(it, method) }
        }
        if (hooks.isEmpty() && advancedHooks.isEmpty()) {
            issues += "$location: patch class has no Prefix/Postfix/Insert/Instrument/Raw hook method"
            return
        }
        hooks.forEach { hook ->
            validateHook(
                hook = hook,
                targetClassNode = targetClassNode,
                targetClass = AgentPatchTargetInspector.normalizeClassName(targetClass),
                targetMethod = targetMethod,
                member = member,
                isPatch2 = isPatch2,
                lookup = lookup,
                location = location,
                issues = issues,
                warnings = warnings,
            )
        }
        advancedHooks.forEach { hook ->
            validateAdvancedHook(
                hook = hook,
                targetMethod = targetMethod,
                lookup = lookup,
                location = location,
                issues = issues,
                warnings = warnings,
            )
        }
    }

    private fun validateAdvancedHook(
        hook: HookMethod,
        targetMethod: MethodNode,
        lookup: TargetLookup,
        location: String,
        issues: MutableList<String>,
        warnings: MutableList<String>,
    ) {
        val method = hook.method
        val hookName = "${method.name}${method.desc}"
        if (method.access and Opcodes.ACC_STATIC == 0) {
            issues += "$location: ${hook.kind} hook $hookName must be static"
        }
        val argTypes = Type.getArgumentTypes(method.desc).map { it.className.replace('$', '.') }
        val returnType = Type.getReturnType(method.desc).className.replace('$', '.')
        when (hook.kind) {
            "instrument" -> {
                if (returnType != JAVASSIST_EXPR_EDITOR) {
                    issues += "$location: SpireInstrumentPatch $hookName must return $JAVASSIST_EXPR_EDITOR, got $returnType"
                }
                if (argTypes.isNotEmpty()) {
                    issues += "$location: SpireInstrumentPatch $hookName must take no parameters"
                }
            }
            "raw" -> {
                if (JAVASSIST_CT_BEHAVIOR !in argTypes) {
                    issues += "$location: SpireRawPatch $hookName must accept a $JAVASSIST_CT_BEHAVIOR parameter"
                }
            }
            "insert" -> {
                val annotations = method.visibleAnnotations.orEmpty() + method.invisibleAnnotations.orEmpty()
                val insertAnnotation = annotations.firstOrNull { it.desc == SPIRE_INSERT_PATCH }
                val values = insertAnnotation?.values.orEmpty().chunked(2).associate { it[0] as String to it[1] }
                val locatorType = values["locator"] as? Type
                if (locatorType != null) {
                    validateInsertLocator(locatorType.className, lookup, location, hookName, issues)
                }
                val localvars = (values["localvars"] as? List<*>)?.mapNotNull { it as? String }.orEmpty()
                if (localvars.isNotEmpty() && !targetMethod.localVariables.isNullOrEmpty()) {
                    val available = targetMethod.localVariables.orEmpty().map { it.name }.toSet()
                    val missing = localvars.filter { it !in available }
                    if (missing.isNotEmpty()) {
                        warnings += "$location: SpireInsertPatch localvars ${missing.joinToString(", ")} not found in target LocalVariableTable (available: ${available.filter { it != "this" }.sorted().take(15).joinToString(", ")})"
                    }
                }
            }
        }
        warnings += "$location: ${hook.kind} hook is only structurally checked; run a game smoke test before enabling"
    }

    private fun validateInsertLocator(
        locatorClassName: String,
        lookup: TargetLookup,
        location: String,
        hookName: String,
        issues: MutableList<String>,
    ) {
        val node = lookup.read(locatorClassName)
        if (node == null) {
            issues += "$location: SpireInsertPatch locator class not found: $locatorClassName"
            return
        }
        if (node.access and (Opcodes.ACC_INTERFACE or Opcodes.ACC_ABSTRACT) != 0) {
            issues += "$location: SpireInsertPatch locator $locatorClassName must be a concrete class"
            return
        }
        val hasNoArgCtor = node.methods.orEmpty().any { it.name == "<init>" && it.desc == "()V" }
        if (!hasNoArgCtor) {
            issues += "$location: SpireInsertPatch locator $locatorClassName must have a no-arg constructor (make nested locators static)"
        }
        if (!extendsType(node, SPIRE_INSERT_LOCATOR, lookup)) {
            issues += "$location: SpireInsertPatch locator $locatorClassName must extend $SPIRE_INSERT_LOCATOR"
        }
    }

    private fun extendsType(start: ClassNode, expectedBinaryName: String, lookup: TargetLookup): Boolean {
        var current: ClassNode? = start
        val visited = HashSet<String>()
        while (current != null && visited.add(current.name)) {
            val superInternal = current.superName ?: return false
            val superBinary = superInternal.replace('/', '.').replace('$', '.')
            if (superBinary == expectedBinaryName) return true
            if (superBinary == "java.lang.Object") return false
            current = lookup.read(superInternal.replace('/', '.'))
        }
        return false
    }

    private fun validateHook(
        hook: HookMethod,
        targetClassNode: ClassNode,
        targetClass: String,
        targetMethod: MethodNode,
        member: String,
        isPatch2: Boolean,
        lookup: TargetLookup,
        location: String,
        issues: MutableList<String>,
        warnings: MutableList<String>,
    ) {
        val method = hook.method
        val hookName = "${method.name}${method.desc}"
        if ((method.access and Opcodes.ACC_STATIC) == 0) {
            issues += "$location: $hookName must be static"
        }

        val targetReturn = Type.getReturnType(targetMethod.desc).className.replace('$', '.')
        val hookReturn = Type.getReturnType(method.desc).className.replace('$', '.')
        if (hook.kind == "insert" || hook.kind == "instrument" || hook.kind == "raw") {
            warnings += "$location: ${hook.kind} hook is only structurally checked; run a game smoke test before enabling"
            return
        }
        if (hook.kind == "prefix") {
            if (hookReturn != "void" && hookReturn != SPIRE_RETURN) {
                issues += "$location: Prefix must return void or SpireReturn, got $hookReturn"
            } else if (hookReturn == SPIRE_RETURN) {
                val genericReturn = spireReturnType(method.signature)
                if (genericReturn != null && !returnsCompatible(genericReturn, targetReturn)) {
                    issues += "$location: Prefix returns SpireReturn<$genericReturn> but target returns $targetReturn"
                }
            }
        } else if (targetReturn == "void") {
            if (hookReturn != "void") {
                issues += "$location: Postfix for a void target must return void, got $hookReturn"
            }
        } else if (hookReturn != "void" && !returnsCompatible(hookReturn, targetReturn)) {
            issues += "$location: Postfix must return void or $targetReturn, got $hookReturn"
        }

        val names = parameterNames(method)
        val argumentTypes = Type.getArgumentTypes(method.desc)
        val targetParams = targetParameterVariableTypes(targetMethod)
        val hasTargetParams = Type.getArgumentTypes(targetMethod.desc).isNotEmpty()
        argumentTypes.forEachIndexed { index, argumentType ->
            val name = names.getOrNull(index)
            val rawTypeName = argumentType.className.replace('$', '.')
            val byRef = isByRefParameter(method, index)
            if (byRef && !rawTypeName.endsWith("[]")) {
                issues += "$location: @ByRef parameter '${name ?: index}' in $hookName must be an array type, got $rawTypeName"
                return@forEachIndexed
            }
            val typeName = if (byRef) rawTypeName.removeSuffix("[]") else rawTypeName
            when {
                name == null -> {
                    if (isPatch2) {
                        issues += "$location: cannot resolve hook parameter $index in $hookName; use Object[] __args or compile with parameter debug information"
                    }
                }
                name == "__args" -> {
                    if (byRef || rawTypeName != "java.lang.Object[]") {
                        issues += "$location: __args must be Object[], got $rawTypeName"
                    }
                }
                name == "__instance" -> {
                    if (member == "<clinit>" || targetMethod.access and Opcodes.ACC_STATIC != 0) {
                        issues += "$location: __instance is invalid for a static target"
                    } else if (typeName != "java.lang.Object" && typeName != targetClass) {
                        warnings += "$location: __instance type $typeName is not the exact target type $targetClass"
                    }
                }
                name == "__result" -> {
                    if (hook.kind != "postfix") {
                        issues += "$location: __result is only valid in a Postfix hook"
                    } else if (byRef) {
                        issues += "$location: __result does not support @ByRef; return the modified value from Postfix instead"
                    } else if (!returnsCompatible(typeName, targetReturn)) {
                        issues += "$location: __result type $typeName does not match target return $targetReturn"
                    }
                }
                name.startsWith("___") -> {
                    val fieldName = name.removePrefix("___")
                    val field = findFieldInHierarchy(targetClassNode, fieldName, lookup)
                    if (field == null) {
                        issues += "$location: field injection $name does not exist on target $targetClass (or its superclasses)"
                    } else if (!parameterTypeCompatible(typeName, field, lookup)) {
                        issues += "$location: field injection $name expects $field but hook uses $typeName"
                    }
                }
                !isPatch2 -> {
                    // Legacy @SpirePatch matches parameters positionally rather than by LocalVariableTable name.
                }
                else -> {
                    val expectedParam = targetParams[name]
                    when {
                        expectedParam != null -> {
                            if (!parameterTypeCompatible(typeName, expectedParam, lookup)) {
                                issues += "$location: named parameter '$name' expects $expectedParam but hook uses $typeName"
                            }
                        }
                        !hasTargetParams -> {
                            issues += "$location: target method has no parameters; named hook parameter '$name' cannot bind"
                        }
                        targetParams.isEmpty() -> {
                            warnings += "$location: target has no LocalVariableTable for parameters; named hook parameter '$name' cannot be matched safely; prefer Object[] __args"
                        }
                        else -> {
                            issues += "$location: named hook parameter '$name' does not match any parameter of target method (available: ${targetParams.keys.joinToString()})"
                        }
                    }
                }
            }
        }
    }

    private fun isByRefParameter(method: MethodNode, index: Int): Boolean {
        val visible = method.visibleParameterAnnotations?.getOrNull(index).orEmpty()
        val invisible = method.invisibleParameterAnnotations?.getOrNull(index).orEmpty()
        return (visible + invisible).any { it.desc == BY_REF }
    }

    private fun findFieldInHierarchy(start: ClassNode, fieldName: String, lookup: TargetLookup): String? {
        var current: ClassNode? = start
        val visited = HashSet<String>()
        while (current != null && visited.add(current.name)) {
            val found = current.fields.orEmpty().firstOrNull { it.name == fieldName }
            if (found != null) return Type.getType(found.desc).className.replace('$', '.')
            val superInternal = current.superName ?: return null
            if (superInternal == "java/lang/Object") return null
            current = lookup.read(superInternal.replace('/', '.'))
        }
        return null
    }

    private fun targetParameterVariableTypes(targetMethod: MethodNode): Map<String, String> {
        val argumentTypes = Type.getArgumentTypes(targetMethod.desc)
        val localVariables = targetMethod.localVariables.orEmpty()
        if (argumentTypes.isEmpty() || localVariables.isEmpty()) return emptyMap()
        val namesBySlot = localVariables
            .asSequence()
            .filter { it.name != "this" }
            .groupBy { it.index }
            .mapValues { (_, variables) -> variables.firstOrNull()?.name }
        val map = LinkedHashMap<String, String>()
        var slot = if (targetMethod.access and org.objectweb.asm.Opcodes.ACC_STATIC == 0) 1 else 0
        argumentTypes.forEach { argType ->
            val paramName = namesBySlot[slot]
            if (paramName != null) {
                map.putIfAbsent(paramName, argType.className.replace('$', '.'))
            }
            slot += if (argType.sort == Type.LONG || argType.sort == Type.DOUBLE) 2 else 1
        }
        return map
    }

    private fun parameterNames(method: MethodNode): List<String?> {
        val argumentTypes = Type.getArgumentTypes(method.desc)
        val localVariables = method.localVariables.orEmpty()
        if (localVariables.isEmpty()) return List(argumentTypes.size) { null }
        val bySlot = localVariables
            .asSequence()
            .filter { it.name != "this" }
            .groupBy { it.index }
            .mapValues { (_, variables) -> variables.firstOrNull()?.name }
        var slot = if (method.access and org.objectweb.asm.Opcodes.ACC_STATIC == 0) 1 else 0
        return argumentTypes.map { type ->
            val name = bySlot[slot]
            slot += if (type.sort == Type.LONG || type.sort == Type.DOUBLE) 2 else 1
            name
        }
    }

    private fun spireReturnType(signature: String?): String? {
        val raw = signature ?: return null
        val marker = "SpireReturn<"
        val start = raw.indexOf(marker)
        if (start < 0) return null
        val after = raw.substring(start + marker.length)
        var depth = 0
        val value = buildString {
            for (ch in after) {
                if (ch == '>' && depth == 0) break
                if (ch == '<') {
                    depth++
                } else if (ch == '>') {
                    depth--
                } else if (depth == 0) {
                    append(ch)
                }
            }
        }
        if (value.isEmpty() || value == "*") return null
        return runCatching {
            when {
                value.startsWith("L") -> Type.getType("${value.substringBefore(';')};").className.replace('$', '.')
                value.startsWith("[") -> Type.getType(value).className.replace('$', '.')
                else -> value
            }
        }.getOrNull()
    }

    private fun parameterTypeCompatible(actual: String, expected: String, lookup: TargetLookup): Boolean {
        if (returnsCompatible(actual, expected)) return true
        val normalizedActual = actual.replace('$', '.')
        val normalizedExpected = expected.replace('$', '.')
        val primitives = setOf("void", "boolean", "byte", "char", "short", "int", "long", "float", "double")
        if (normalizedExpected in primitives || normalizedActual in primitives) return false
        if (normalizedActual == "java.lang.Object") return true
        if (normalizedExpected.endsWith("[]") || normalizedActual.endsWith("[]")) return false
        // Walk superclasses and interfaces of `expected` to accept valid supertype bindings.
        val queue = ArrayDeque<String>()
        val visited = HashSet<String>()
        queue.add(normalizedExpected)
        visited.add(normalizedExpected)
        while (queue.isNotEmpty() && visited.size <= 64) {
            val currentName = queue.removeFirst()
            val node = lookup.read(currentName) ?: continue
            val superName = node.superName?.replace('/', '.')?.replace('$', '.')
            if (superName != null) {
                if (superName == normalizedActual) return true
                if (superName != "java.lang.Object" && visited.add(superName)) {
                    queue.add(superName)
                }
            }
            for (iface in node.interfaces.orEmpty()) {
                val ifaceName = iface.replace('/', '.').replace('$', '.')
                if (ifaceName == normalizedActual) return true
                if (visited.add(ifaceName)) {
                    queue.add(ifaceName)
                }
            }
        }
        return false
    }

    private fun returnsCompatible(actual: String, expected: String): Boolean {
        val normalizedActual = actual.replace('$', '.')
        val normalizedExpected = expected.replace('$', '.')
        if (normalizedActual == normalizedExpected) return true
        if (expected == "void" && actual == "java.lang.Void") return true
        val wrappers = mapOf(
            "boolean" to "java.lang.Boolean",
            "byte" to "java.lang.Byte",
            "char" to "java.lang.Character",
            "short" to "java.lang.Short",
            "int" to "java.lang.Integer",
            "long" to "java.lang.Long",
            "float" to "java.lang.Float",
            "double" to "java.lang.Double",
        )
        return wrappers[normalizedExpected] == normalizedActual || wrappers[normalizedActual] == normalizedExpected
    }

    private fun resolveParameterTypes(spec: PatchSpec): ParameterTypes {
        val typez = spec.paramtypez
        val paramtypes = spec.paramtypes
        val hasTypez = typez != null
        val hasParamtypes = paramtypes != null && paramtypes.none { it.equals("DEFAULT", ignoreCase = true) }
        val typezNames = typez.orEmpty().map { it.className.replace('$', '.') }
        val paramtypeNames = paramtypes.orEmpty().map(AgentPatchTargetInspector::normalizeTypeName)
        val conflict = hasTypez && hasParamtypes && typezNames != paramtypeNames
        return when {
            conflict -> ParameterTypes(explicit = true, types = typezNames, conflict = true)
            hasTypez -> ParameterTypes(explicit = true, types = typezNames, conflict = false)
            hasParamtypes -> ParameterTypes(explicit = true, types = paramtypeNames, conflict = false)
            else -> ParameterTypes(explicit = false, types = emptyList(), conflict = false)
        }
    }

    private fun patchAnnotations(node: ClassNode): List<PatchSpec> {
        val annotations = node.visibleAnnotations.orEmpty() + node.invisibleAnnotations.orEmpty()
        return annotations.flatMap { annotation ->
            when (annotation.desc) {
                SPIRE_PATCH -> listOf(annotation.toPatchSpec(isPatch2 = false))
                SPIRE_PATCH2 -> listOf(annotation.toPatchSpec(isPatch2 = true))
                SPIRE_PATCHES, SPIRE_PATCHES2 -> annotation.containerValues()
                    .mapNotNull { nested ->
                        when (nested.desc) {
                            SPIRE_PATCH -> nested.toPatchSpec(isPatch2 = false)
                            SPIRE_PATCH2 -> nested.toPatchSpec(isPatch2 = true)
                            else -> null
                        }
                    }
                else -> emptyList()
            }
        }
    }

    private fun AnnotationNode.toPatchSpec(isPatch2: Boolean): PatchSpec {
        val values = values.orEmpty().chunked(2).associate { pair -> pair[0] as String to pair[1] }
        val targetClass = (values["clz"] as? Type)?.className
            ?: (values["cls"] as? String).orEmpty()
        val member = (values["method"] as? String).orEmpty()
        val typez = (values["paramtypez"] as? List<*>)?.mapNotNull { it as? Type }
        val paramtypes = (values["paramtypes"] as? List<*>)?.mapNotNull { it as? String }
        return PatchSpec(targetClass, member, typez, paramtypes, isPatch2)
    }

    private fun AnnotationNode.containerValues(): List<AnnotationNode> {
        val values = values.orEmpty().chunked(2).associate { pair -> pair[0] as String to pair[1] }
        return (values["value"] as? List<*>)?.mapNotNull { it as? AnnotationNode }.orEmpty()
    }

    private data class PatchSpec(
        val targetClassName: String,
        val memberName: String,
        val paramtypez: List<Type>?,
        val paramtypes: List<String>?,
        val isPatch2: Boolean,
    )

    private data class ParameterTypes(
        val explicit: Boolean,
        val types: List<String>,
        val conflict: Boolean,
    )

    private data class HookMethod(
        val kind: String,
        val method: MethodNode,
    )

    private class TargetLookup(private val classpath: List<File>) {
        private val cache = HashMap<String, ClassNode?>()

        fun read(className: String): ClassNode? {
            val normalized = AgentPatchTargetInspector.normalizeClassName(className)
            if (cache.containsKey(normalized)) return cache[normalized]
            val bytes = classpath.asSequence().mapNotNull { entry ->
                readBytes(entry, normalized)?.let { entry to it }
            }.firstOrNull()?.second
            val node = bytes?.let { runCatching { AgentPatchTargetInspector.readClassNode(it) }.getOrNull() }
            cache[normalized] = node
            return node
        }

        private fun readBytes(entry: File, className: String): ByteArray? {
            val internalName = className.replace('.', '/')
            if (entry.isDirectory) return File(entry, "$internalName.class").takeIf(File::isFile)?.readBytes()
            if (!entry.isFile) return null
            return runCatching {
                java.util.zip.ZipFile(entry).use { zip ->
                    zip.getEntry("$internalName.class")?.let { zip.getInputStream(it).use { input -> input.readBytes() } }
                }
            }.getOrNull()
        }
    }
}
