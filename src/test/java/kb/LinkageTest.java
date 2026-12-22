/*
 * Copyright 2026 GhidraKB contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package kb;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.IOException;
import java.lang.invoke.MethodType;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import org.junit.Test;

/**
 * Everything GhidraKB's compiled classes use -- every class, method and field,
 * Ghidra's and Java's -- exists in the Ghidra and Java the tests run on.
 *
 * One jar, compiled against the oldest supported Ghidra, runs on all of them,
 * and Java only looks a method up when it's first called: one that a newer
 * Ghidra dropped would otherwise be found by whoever clicks the button that
 * needs it. This covers the panels and dialogs that have no test of their own.
 */
public class LinkageTest {

    private static final int UTF8 = 1, INTEGER = 3, FLOAT = 4, LONG = 5, DOUBLE = 6, CLASS = 7, STRING = 8,
            FIELD = 9, METHOD = 10, INTERFACE_METHOD = 11, NAME_AND_TYPE = 12, METHOD_HANDLE = 15,
            METHOD_TYPE = 16, DYNAMIC = 17, INVOKE_DYNAMIC = 18, MODULE = 19, PACKAGE = 20;

    private final ClassLoader loader = LinkageTest.class.getClassLoader();
    private final Map<Class<?>, Map<String, Integer>> declared = new HashMap<>();
    private final Set<String> problems = new TreeSet<>();
    private int checked;

    @Test
    public void everythingTheExtensionUsesExists() throws Exception {
        List<byte[]> classes = extensionClasses();
        assertTrue("found only " + classes.size() + " classes", classes.size() > 100);
        for (byte[] bytes : classes) {
            check(bytes);
        }
        assertEquals("Missing on this Ghidra:\n" + String.join("\n", problems), 0, problems.size());
        assertTrue("checked only " + checked + " references", checked > 2000);
    }

    /** With -PkbJar, the tests really do run that jar. */
    @Test
    public void theGivenJarIsTheOneTested() throws Exception {
        String jar = System.getProperty("kb.jar");
        if (jar != null) {
            assertEquals(new File(jar).getCanonicalFile(), codeSource().getCanonicalFile());
        }
    }

    @Test
    public void whatIsMissingIsNoticed() throws Exception {
        checkMember("here", METHOD, "java/lang/String", "length", "()I");
        checkMember("here", INTERFACE_METHOD, "java/util/List", "size", "()I");
        checkMember("here", FIELD, "java/io/File", "separator", "Ljava/lang/String;");
        checkMember("here", METHOD, "java/util/ArrayList", "containsAll", "(Ljava/util/Collection;)Z"); // inherited
        assertEquals(problems.toString(), 0, problems.size());

        checkMember("a", METHOD, "java/lang/String", "noSuchMethod", "()I");
        checkMember("b", METHOD, "java/lang/String", "length", "()J"); // another return type
        checkMember("c", METHOD, "java/util/List", "size", "()I"); // a class turned interface
        checkMember("d", FIELD, "java/io/File", "noSuchField", "I");
        checkMember("e", METHOD, "ghidra/NoSuchClass", "x", "()V");
        checkMember("f", METHOD, "java/lang/String", "rangeCheck", "([CII)Ljava/lang/Void;"); // private
        assertEquals(problems.toString(), 6, problems.size());

        problems.clear();
        checkImplemented(java.util.AbstractList.class); // abstract itself: nothing to say
        checkImplemented(java.util.ArrayList.class);
        assertEquals(problems.toString(), 0, problems.size());
    }

    // -- reading the classes

    private static File codeSource() throws Exception {
        return new File(KnowledgeBasePlugin.class.getProtectionDomain().getCodeSource().getLocation().toURI());
    }

    private static List<byte[]> extensionClasses() throws Exception {
        List<byte[]> classes = new ArrayList<>();
        File source = codeSource();
        if (source.isDirectory()) {
            try (Stream<Path> files = Files.walk(source.toPath())) {
                for (Path file : files.filter(f -> f.toString().endsWith(".class")).toList()) {
                    classes.add(Files.readAllBytes(file));
                }
            }
            return classes;
        }
        try (ZipFile jar = new ZipFile(source)) {
            for (ZipEntry entry : jar.stream().filter(e -> e.getName().endsWith(".class")).toList()) {
                classes.add(jar.getInputStream(entry).readAllBytes());
            }
        }
        return classes;
    }

    /** Looks up what a class file's constant pool names. */
    private void check(byte[] bytes) throws IOException {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes));
        assertEquals(0xCAFEBABE, in.readInt());
        in.readInt(); // class file version
        int count = in.readUnsignedShort();
        int[] tag = new int[count], a = new int[count], b = new int[count];
        String[] text = new String[count];
        for (int i = 1; i < count; i++) {
            tag[i] = in.readUnsignedByte();
            switch (tag[i]) {
                case UTF8 -> text[i] = in.readUTF();
                case INTEGER, FLOAT -> in.readInt();
                case LONG, DOUBLE -> {
                    in.readLong();
                    i++; // they take two places
                }
                case CLASS, STRING, METHOD_TYPE, MODULE, PACKAGE -> a[i] = in.readUnsignedShort();
                case FIELD, METHOD, INTERFACE_METHOD, NAME_AND_TYPE, DYNAMIC, INVOKE_DYNAMIC -> {
                    a[i] = in.readUnsignedShort();
                    b[i] = in.readUnsignedShort();
                }
                case METHOD_HANDLE -> {
                    in.readUnsignedByte();
                    in.readUnsignedShort();
                }
                default -> throw new IOException("Unknown constant " + tag[i]);
            }
        }
        in.readUnsignedShort(); // access flags
        String self = text[a[in.readUnsignedShort()]];
        for (int i = 1; i < count; i++) {
            if (tag[i] == CLASS) {
                find(self, text[a[i]]);
            } else if (tag[i] == FIELD || tag[i] == METHOD || tag[i] == INTERFACE_METHOD) {
                checkMember(self, tag[i], text[a[a[i]]], text[a[b[i]]], text[b[b[i]]]);
            }
        }
        Class<?> loaded = find(self, self);
        assertNotNull(self, loaded);
        checkImplemented(loaded);
    }

    // -- looking them up

    private Class<?> find(String from, String name) {
        try {
            return Class.forName(name.replace('/', '.'), false, loader);
        } catch (ClassNotFoundException | LinkageError e) {
            problems.add(from + " uses " + name + ": " + e);
            return null;
        }
    }

    private void checkMember(String from, int tag, String owner, String name, String descriptor) {
        if (owner.startsWith("[")) {
            return; // an array's clone()
        }
        checked++;
        Class<?> type = find(from, owner);
        if (type == null) {
            return;
        }
        String what = from + " uses " + owner + "." + name + descriptor;
        try {
            if (tag != FIELD && type.isInterface() != (tag == INTERFACE_METHOD)) {
                problems.add(what + ": " + owner + (type.isInterface() ? " is now an interface" : " is now a class"));
                return;
            }
            Integer modifiers = lookUp(type, (tag == FIELD ? "." : "") + name + descriptor);
            if (modifiers == null) {
                problems.add(what + ": not there");
            } else if (Modifier.isPrivate(modifiers) && !owner.startsWith("kb/")) {
                problems.add(what + ": private");
            }
        } catch (LinkageError e) {
            problems.add(what + ": " + e);
        }
    }

    /** The modifiers of a type's own or inherited member, null if it has none. */
    private Integer lookUp(Class<?> type, String member) {
        Integer own = members(type).get(member);
        if (own != null || member.startsWith("<init>")) {
            return own;
        }
        List<Class<?>> parents = new ArrayList<>(List.of(type.getInterfaces()));
        if (type.getSuperclass() != null) {
            parents.add(0, type.getSuperclass());
        } else if (type.isInterface()) {
            parents.add(Object.class);
        }
        for (Class<?> parent : parents) {
            Integer inherited = lookUp(parent, member);
            if (inherited != null) {
                return inherited;
            }
        }
        return null;
    }

    private Map<String, Integer> members(Class<?> type) {
        return declared.computeIfAbsent(type, t -> {
            Map<String, Integer> members = new HashMap<>();
            for (Method m : t.getDeclaredMethods()) {
                members.put(m.getName() + descriptor(m.getReturnType(), m.getParameterTypes()), m.getModifiers());
            }
            for (Constructor<?> c : t.getDeclaredConstructors()) {
                members.put("<init>" + descriptor(void.class, c.getParameterTypes()), c.getModifiers());
            }
            for (Field f : t.getDeclaredFields()) {
                members.put("." + f.getName() + f.getType().descriptorString(), f.getModifiers());
            }
            return members;
        });
    }

    private static String descriptor(Class<?> result, Class<?>[] parameters) {
        return MethodType.methodType(result, parameters).toMethodDescriptorString();
    }

    /** A class that isn't abstract has every method its interfaces and parents
     *  ask for, including any a newer Ghidra added. */
    private void checkImplemented(Class<?> type) {
        if (type.isInterface() || Modifier.isAbstract(type.getModifiers())) {
            return;
        }
        try {
            Set<String> wanted = new HashSet<>(), done = new HashSet<>();
            for (Method m : type.getMethods()) {
                (Modifier.isAbstract(m.getModifiers()) ? wanted : done).add(signature(m));
            }
            for (Class<?> c = type; c != null; c = c.getSuperclass()) {
                for (Method m : c.getDeclaredMethods()) {
                    if (!Modifier.isAbstract(m.getModifiers())) {
                        done.add(signature(m));
                    } else if (!done.contains(signature(m))) {
                        wanted.add(signature(m));
                    }
                }
            }
            wanted.removeAll(done);
            for (String missing : wanted) {
                problems.add(type.getName() + " doesn't implement " + missing);
            }
        } catch (LinkageError e) {
            problems.add(type.getName() + ": " + e);
        }
    }

    private static String signature(Method m) {
        return m.getName() + descriptor(void.class, m.getParameterTypes());
    }
}
