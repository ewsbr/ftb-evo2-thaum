package evo2restore;

import evo2restore.util.Asm;
import evo2restore.util.Hashes;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Adds two null guards to Thaumaturge 1.1.0 and stops its aspect calculator from zeroing items that split from
 * a block.
 *
 * Thaumaturge calls {@code CraftingRecipe.assemble(CraftingInput.EMPTY)} while indexing aspects and dereferences
 * the result. Cyclops Core's {@code RecipeCraftingShapedCustomOutput} returns null there, so the server crashes on
 * world load. https://github.com/Leclowndu93150/Thaumaturge/issues/617
 */
final class ThaumPatch {
    private static final String PKG = "com/leclowndu93150/thaumaturge/content/aspect/";
    private static final String CRAFTING = PKG + "CraftingAspectContributor.class";
    private static final String SPLIT = PKG + "SplitConservation.class";
    private static final String DERIVATION = PKG + "RecipeAspectDerivation.class";
    private static final Map<String, String> PATCHED_SHA1 = Map.of(
            CRAFTING, "69c02619820ba3e196d2a0cee4e493f8d84693f3",
            SPLIT, "ab0a2d19e326d3c7fbd126391c6093b2e29fa095",
            DERIVATION, "a52d9766cc47919039b225ad0d38ae00c72d7e37");
    private static final String ITEM_STACK = "net/minecraft/world/item/ItemStack";
    private static final String ASPECT_LIST = "com/leclowndu93150/thaumaturge/api/aspect/AspectList";
    private static final int MAX_AMOUNT_PER_ASPECT = 500;
    private static final int SHARE_LOCAL = 6;
    private static final String SPLIT_RECORD = PKG + "SplitConservation$Split";
    private static final String ITEM = "net/minecraft/world/item/Item";
    private static final int DECLARED_ARG = 2;
    private static final int SPLIT_LOCAL = 7;
    private static final int PART_LOCAL = 9;
    private static final String ITEM_INSTANCE = "net/minecraft/world/item/ItemInstance";
    private static final String ITEM_STACK_TEMPLATE = "net/minecraft/world/item/ItemStackTemplate";
    private static final String HOLDER = "net/minecraft/core/Holder";

    private ThaumPatch() {}

    static byte[] patchJar(byte[] original) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(original.length);
        int patched = 0;
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(original));
                ZipOutputStream zip = new ZipOutputStream(out)) {
            for (ZipEntry entry; (entry = in.getNextEntry()) != null; ) {
                byte[] data = in.readAllBytes();
                if (entry.getName().equals(CRAFTING)) {
                    data = verified(entry.getName(), patchOutputOf(data));
                    patched++;
                } else if (entry.getName().equals(SPLIT)) {
                    data = verified(entry.getName(), patchSettle(patchCut(patchUniformOf(data))));
                    patched++;
                } else if (entry.getName().equals(DERIVATION)) {
                    data = verified(entry.getName(), patchFromIngredients(data));
                    patched++;
                }
                ZipEntry copy = new ZipEntry(entry.getName());
                copy.setTime(entry.getTime());
                zip.putNextEntry(copy);
                zip.write(data);
                zip.closeEntry();
            }
        }
        if (patched != PATCHED_SHA1.size()) {
            throw new IOException("expected " + PATCHED_SHA1.size() + " classes to patch, found " + patched);
        }
        return out.toByteArray();
    }

    static boolean isPatched(byte[] jar) throws IOException {
        int matches = 0;
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(jar))) {
            for (ZipEntry entry; (entry = in.getNextEntry()) != null; ) {
                String expected = PATCHED_SHA1.get(entry.getName());
                if (expected != null && expected.equals(Hashes.sha1(in.readAllBytes()))) matches++;
            }
        }
        return matches == PATCHED_SHA1.size();
    }

    private static byte[] verified(String name, byte[] data) throws IOException {
        String actual = Hashes.sha1(data);
        if (!actual.equals(PATCHED_SHA1.get(name))) {
            throw new IOException("patched " + name + " has SHA-1 " + actual + ", expected " + PATCHED_SHA1.get(name));
        }
        return data;
    }

    /** {@code return value;} becomes {@code if (value == null) return ItemStack.EMPTY; return value;}. */
    private static byte[] patchOutputOf(byte[] bytes) {
        return Asm.transform(bytes, "outputOf", mv -> new MethodVisitor(Opcodes.ASM9, mv) {
            @Override
            public void visitInsn(int opcode) {
                if (opcode != Opcodes.ARETURN) {
                    super.visitInsn(opcode);
                    return;
                }
                Label ok = new Label();
                super.visitInsn(Opcodes.DUP);
                super.visitJumpInsn(Opcodes.IFNONNULL, ok);
                super.visitInsn(Opcodes.POP);
                super.visitFieldInsn(Opcodes.GETSTATIC, ITEM_STACK, "EMPTY", "L" + ITEM_STACK + ";");
                super.visitInsn(Opcodes.ARETURN);
                super.visitLabel(ok);
                super.visitInsn(Opcodes.ARETURN);
            }
        });
    }

    /**
     * {@code int share = whole.amountOf(aspect) * wholes / parts;} becomes
     * {@code int share = amount >= 500 ? Integer.MAX_VALUE : amount * wholes / parts;}.
     *
     * A whole at the per-aspect cap is worth less than its parts, so cutting each part to a ninth of its whole zeroes
     * every compression tier more than two below a capped one. With Compressium this removes the aspects of coal, iron, stone and
     * every other block that has a compressed form, including items that declare base aspects.
     */
    private static byte[] patchCut(byte[] bytes) {
        return Asm.transform(bytes, "cut", mv -> new MethodVisitor(Opcodes.ASM9, mv) {
            private Label stored;

            @Override
            public void visitMethodInsn(int op, String owner, String name, String desc, boolean itf) {
                super.visitMethodInsn(op, owner, name, desc, itf);
                if (!owner.equals(ASPECT_LIST) || !name.equals("amountOf")) return;
                if (stored != null) throw new IllegalStateException("cut calls amountOf more than once");
                stored = new Label();
                Label below = new Label();
                super.visitInsn(Opcodes.DUP);
                super.visitIntInsn(Opcodes.SIPUSH, MAX_AMOUNT_PER_ASPECT);
                super.visitJumpInsn(Opcodes.IF_ICMPLT, below);
                super.visitInsn(Opcodes.POP);
                super.visitLdcInsn(Integer.MAX_VALUE);
                super.visitVarInsn(Opcodes.ISTORE, SHARE_LOCAL);
                super.visitJumpInsn(Opcodes.GOTO, stored);
                super.visitLabel(below);
            }

            @Override
            public void visitVarInsn(int opcode, int var) {
                super.visitVarInsn(opcode, var);
                if (stored != null && opcode == Opcodes.ISTORE && var == SHARE_LOCAL) {
                    super.visitLabel(stored);
                    stored = null;
                }
            }

            @Override
            public void visitEnd() {
                if (stored != null) throw new IllegalStateException("cut never stores the share in local " + SHARE_LOCAL);
                super.visitEnd();
            }
        });
    }

    /**
     * {@code AspectList cut = cut(part, whole, split);} in {@code settle} becomes
     * {@code AspectList cut = declared.contains(split.part()) ? part : cut(part, whole, split);}.
     *
     * Raising runs once in recipe order, so {@code compressium:iron_1} is raised from the iron block's declared
     * metallum45 before the block itself is raised to 135. Cutting then leaves iron, gold and copper ingots at a third
     * of their declared aspects, and their nuggets and ice with none.
     */
    private static byte[] patchSettle(byte[] bytes) {
        return Asm.transform(bytes, "settle", mv -> new MethodVisitor(Opcodes.ASM9, mv) {
            private int guarded;

            @Override
            public void visitMethodInsn(int op, String owner, String name, String desc, boolean itf) {
                super.visitMethodInsn(op, owner, name, desc, itf);
                if (op != Opcodes.INVOKESTATIC || !owner.equals(PKG + "SplitConservation") || !name.equals("cut")) return;
                Label cut = new Label();
                super.visitVarInsn(Opcodes.ALOAD, DECLARED_ARG);
                super.visitVarInsn(Opcodes.ALOAD, SPLIT_LOCAL);
                super.visitMethodInsn(Opcodes.INVOKEVIRTUAL, SPLIT_RECORD, "part", "()L" + ITEM + ";", false);
                super.visitMethodInsn(Opcodes.INVOKEINTERFACE, "java/util/Set", "contains", "(Ljava/lang/Object;)Z", true);
                super.visitJumpInsn(Opcodes.IFEQ, cut);
                super.visitInsn(Opcodes.POP);
                super.visitVarInsn(Opcodes.ALOAD, PART_LOCAL);
                super.visitLabel(cut);
                guarded++;
            }

            @Override
            public void visitEnd() {
                if (guarded != 1) throw new IllegalStateException("settle calls cut " + guarded + " times, expected 1");
                super.visitEnd();
            }
        });
    }

    /**
     * {@code if (!stack.isEmpty())} in {@code fromIngredients} becomes {@code if (!stack.isEmpty() && !staysInGrid)},
     * where {@code staysInGrid} is whether the item's crafting remainder is the same item.
     *
     * Tools that stay in the grid, such as EnergizedPower's hammers and cutters, are otherwise counted as consumed.
     * Every plate and wire made with the wooden hammer then has only herba, and the metal's aspects are lost because
     * the cheapest recipe wins. A remainder that throws counts as consumed, as before.
     */
    private static byte[] patchFromIngredients(byte[] bytes) {
        return Asm.transform(bytes, "fromIngredients", mv -> new MethodVisitor(Opcodes.ASM9, mv) {
            private int guarded;

            @Override
            public void visitMethodInsn(int op, String owner, String name, String desc, boolean itf) {
                if (!owner.equals(ITEM_STACK) || !name.equals("isEmpty")) {
                    super.visitMethodInsn(op, owner, name, desc, itf);
                    return;
                }
                guarded++;
                Label notEmpty = new Label();
                Label tryStart = new Label();
                Label tryEnd = new Label();
                Label threw = new Label();
                Label noRemainder = new Label();
                Label same = new Label();
                Label end = new Label();
                super.visitTryCatchBlock(tryStart, tryEnd, threw, "java/lang/RuntimeException");
                super.visitInsn(Opcodes.DUP);
                super.visitMethodInsn(Opcodes.INVOKEVIRTUAL, ITEM_STACK, "isEmpty", "()Z", false);
                super.visitJumpInsn(Opcodes.IFEQ, notEmpty);
                super.visitInsn(Opcodes.POP);
                super.visitInsn(Opcodes.ICONST_1);
                super.visitJumpInsn(Opcodes.GOTO, end);
                super.visitLabel(notEmpty);
                super.visitLabel(tryStart);
                super.visitInsn(Opcodes.DUP);
                super.visitMethodInsn(Opcodes.INVOKEVIRTUAL, ITEM_STACK, "getItem", "()L" + ITEM + ";", false);
                super.visitInsn(Opcodes.DUP_X1);
                super.visitInsn(Opcodes.SWAP);
                super.visitMethodInsn(Opcodes.INVOKEVIRTUAL, ITEM, "getCraftingRemainder",
                        "(L" + ITEM_INSTANCE + ";)L" + ITEM_STACK_TEMPLATE + ";", false);
                super.visitInsn(Opcodes.DUP);
                super.visitJumpInsn(Opcodes.IFNULL, noRemainder);
                super.visitMethodInsn(Opcodes.INVOKEVIRTUAL, ITEM_STACK_TEMPLATE, "item", "()L" + HOLDER + ";", false);
                super.visitMethodInsn(Opcodes.INVOKEINTERFACE, HOLDER, "value", "()Ljava/lang/Object;", true);
                super.visitLabel(tryEnd);
                super.visitJumpInsn(Opcodes.IF_ACMPEQ, same);
                super.visitInsn(Opcodes.ICONST_0);
                super.visitJumpInsn(Opcodes.GOTO, end);
                super.visitLabel(same);
                super.visitInsn(Opcodes.ICONST_1);
                super.visitJumpInsn(Opcodes.GOTO, end);
                super.visitLabel(noRemainder);
                super.visitInsn(Opcodes.POP2);
                super.visitInsn(Opcodes.ICONST_0);
                super.visitJumpInsn(Opcodes.GOTO, end);
                super.visitLabel(threw);
                super.visitInsn(Opcodes.POP);
                super.visitInsn(Opcodes.ICONST_0);
                super.visitLabel(end);
            }

            @Override
            public void visitEnd() {
                if (guarded != 1) throw new IllegalStateException("fromIngredients calls isEmpty " + guarded + " times, expected 1");
                super.visitEnd();
            }
        });
    }

    /** {@code output.isEmpty()} is preceded by {@code if (output == null) return Optional.empty();}. */
    private static byte[] patchUniformOf(byte[] bytes) {
        return Asm.transform(bytes, "uniformOf", mv -> new MethodVisitor(Opcodes.ASM9, mv) {
            @Override
            public void visitMethodInsn(int op, String owner, String name, String desc, boolean itf) {
                if (owner.equals(ITEM_STACK) && name.equals("isEmpty") && desc.equals("()Z")) {
                    Label ok = new Label();
                    super.visitInsn(Opcodes.DUP);
                    super.visitJumpInsn(Opcodes.IFNONNULL, ok);
                    super.visitInsn(Opcodes.POP);
                    super.visitMethodInsn(
                            Opcodes.INVOKESTATIC, "java/util/Optional", "empty", "()Ljava/util/Optional;", false);
                    super.visitInsn(Opcodes.ARETURN);
                    super.visitLabel(ok);
                }
                super.visitMethodInsn(op, owner, name, desc, itf);
            }
        });
    }
}
