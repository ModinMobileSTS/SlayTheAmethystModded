# ModTheSpire Patching + Amethyst Android Runtime Guide

Concise reference for writing safe, Java 8 ModTheSpire patches in this launcher.
Always verify exact target overloads and `local_variables` with `inspect_agent_patch_target` (or `describe_agent_api_class`) instead of guessing.

## 1. `@SpirePatch2` Fundamentals

Prefer `@SpirePatch2` over legacy `@SpirePatch`: parameters match by **name** (`__instance`, `__result`, `___field`, target parameter names, or `Object[] __args`) instead of fragile positional order.

```java
@SpirePatch2(
    clz = AbstractCard.class, // use cls = "pkg.HiddenClass" only when the type is not public/on classpath
    method = "use",
    paramtypez = { AbstractPlayer.class, AbstractMonster.class } // always declare explicitly
)
public class MyCardUsePatch {
    @SpirePrefixPatch
    public static void prefix(AbstractCard __instance, AbstractPlayer p, AbstractMonster m) {
        // ...
    }
}
```

Special `method` constants:
- `SpirePatch.CONSTRUCTOR` (`"<ctor>"`) — target constructor. In **`Postfix`**, `__instance` is initialized and safe to mutate; in **`Prefix`**, `__instance` is NOT available.
- `SpirePatch.STATICINITIALIZER` (`"<staticinit>"`) — static initializer (`static {}`); never takes `__instance`.
- `SpirePatch.CLASS` (`"<class>"`) — used with `@SpireField` to add fields to a class (no Prefix/Postfix hook needed).

## 2. `Prefix`, `Postfix`, `SpireReturn`, and `@ByRef`

- **Early return from `Prefix`**: return `SpireReturn<T>` (or `SpireReturn<Void>` for `void` methods):
  - Continue normally: `return SpireReturn.Continue();`
  - Skip target and return a value: `return SpireReturn.Return(value);`
  - Skip a `void` target: `return SpireReturn.Return();` (no argument!)
- **Modify return value in `Postfix`**: return the target's return type and accept `<ReturnType> __result`. Do **not** put `@ByRef` on `__result`.
- **Read private/inherited fields**: prefix the field name with **three underscores**: `int ___baseDamage`. Inherited fields from superclasses (e.g. `AbstractCard`, `AbstractCreature`) work directly.
- **Mutate parameters or fields with `@ByRef`**: wrap the type in a 1D array (`int[]`, `AbstractMonster[]`):

```java
@SpirePrefixPatch
public static void modifyDamage(
    AbstractCard __instance,
    @ByRef int[] ___baseDamage,
    @ByRef int[] damageAmount // exact parameter name from inspect_agent_patch_target
) {
    ___baseDamage[0] += 2;
    damageAmount[0] = Math.max(0, damageAmount[0]);
}
```

- When the target has no `LocalVariableTable`, use `Object[] __args` (elements can be read or reassigned in `Prefix`).
- **Never use `@SpirePatch` `Replace`** unless truly impossible otherwise; it breaks compatibility with every other mod patching that method.

## 3. `SpireInsertPatch` + `SpireInsertLocator`

Use `SpireInsertPatch` when you must run in the middle of a method. Inspect the method's bytecode with `inspect_agent_patch_target(include_bytecode=true)` first so you pick a unique matcher and exact `localvars` names.

```java
@SpirePatch2(clz = AbstractPlayer.class, method = "damage", paramtypez = { DamageInfo.class })
public class DamageInsertPatch {
    @SpireInsertPatch(locator = Locator.class, localvars = { "damageAmount" })
    public static void insert(AbstractPlayer __instance, @ByRef int[] damageAmount) {
        damageAmount[0] = Math.min(damageAmount[0], 10);
    }

    public static class Locator extends SpireInsertLocator {
        @Override
        public int[] Locate(CtBehavior ctMethodToPatch) throws Exception {
            Matcher matcher = new Matcher.MethodCallMatcher(AbstractPlayer.class, "decrementBlock");
            return LineFinder.findInOrder(ctMethodToPatch, matcher);
        }
    }
}
```

Locator rules that prevent runtime `PatchingException`:
- Nested `Locator` classes **must be `public static`** with a public no-arg constructor (non-static inner classes fail to instantiate).
- Common matchers: `Matcher.MethodCallMatcher(Owner.class, "method")`, `Matcher.FieldAccessMatcher(Owner.class, "field")`, `Matcher.NewExprMatcher(Target.class)`.
- Use `LineFinder.findAllInOrder(...)` when inserting at every matching call site, or pass a preceding `List<Matcher>` to disambiguate.
- Every name in `localvars` must exist in the target method's `LocalVariableTable` at the insertion point.

## 4. `SpireInstrumentPatch` (`ExprEditor`)

Use `SpireInstrumentPatch` to rewrite one call or field access inside a large method without replacing the whole method.

```java
@SpireInstrumentPatch
public static ExprEditor instrument() {
    return new ExprEditor() {
        @Override
        public void edit(MethodCall m) throws CannotCompileException {
            if (m.getClassName().equals(AbstractDungeon.class.getName()) && m.getMethodName().equals("getRandomMonster")) {
                m.replace("{ $_ = com.example.MyHelper.pickMonster($proceed($$)); }");
            }
        }
    };
}
```

Javassist snippet pitfalls:
- The `instrument()` method must be `public static`, take **zero parameters**, and return `javassist.expr.ExprEditor`.
- Javassist compiles the `replace(...)` string **without Java imports**: always write **fully qualified class names** (e.g. `com.example.MyHelper`, `java.lang.Math`) inside the string!
- Inside `replace`: `$_` is the result of the replaced expression (required for non-void calls), `$0` is the callee target, `$1`, `$2`... are arguments, and `$proceed($$)` invokes the original expression.
- Avoid Java 8 lambdas, generics, or enhanced-for loops inside Javassist string snippets; call a static Java helper method instead.

## 5. `@SpireField` and `@SpireEnum`

Add custom per-instance state to any existing class:
```java
@SpirePatch2(clz = AbstractCard.class, method = SpirePatch.CLASS)
public class MyCardFields {
    public static SpireField<Boolean> empowered = new SpireField<>(() -> false);
}
// Read/write: MyCardFields.empowered.get(card); MyCardFields.empowered.set(card, true);
```

Add custom enum constants (e.g. card tags or colors):
```java
public class MyEnums {
    @SpireEnum
    public static AbstractCard.CardTags MY_TAG;
}
```

## 6. `ReflectionHacks`

When patching or reading private members outside the patched class (or across optional mods):
- `ReflectionHacks.getPrivate(obj, Owner.class, "fieldName")`
- `ReflectionHacks.setPrivate(obj, Owner.class, "fieldName", value)`
- `ReflectionHacks.privateMethod(Owner.class, "methodName", Param1.class).invoke(obj, arg1)`
- Confirm exact method signatures with `describe_agent_api_class("basemod.ReflectionHacks")`.

## 7. Java 8 & Amethyst (Android) Runtime Pitfalls

- **Strict Java 8 only**: compilation is pinned to `-source 1.8 -target 1.8`. Do **not** use `var`, `List.of(...)`, `Map.of(...)`, `String.isBlank()`, `switch` expressions, records, or text blocks.
- **Case-sensitive resource paths**: Android/Linux filesystems and JAR entries are case-sensitive. Always match exact path casing from `list_agent_mod_entries` / `search_agent_mod`.
- **No `java.awt.*` / `javax.swing.*` UI**: the embedded Android JRE does not support desktop AWT windows or dialogs. Use libGDX / Slay the Spire UI APIs only.
- **Strict JSON**: Slay the Spire's Gson parser crashes on trailing commas, comments, or invalid escapes in `ModTheSpire.json` and localization `*.json`. Always keep JSON valid UTF-8.
- **Case-sensitive `ModTheSpire.json` dependencies**: copy the exact `modid` casing from the parent or dependency mod's `ModTheSpire.json`.
- **No `.java` files outside `src/`**: place all Java sources under `src/<package>/...` so only compiled `.class` files and resources ship in the packaged JAR.
