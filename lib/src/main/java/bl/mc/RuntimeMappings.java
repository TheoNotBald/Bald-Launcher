package bl.mc;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class RuntimeMappings {

    private static final Map<String, String[]> classes = new HashMap<>();
    private static final Map<String, String> namedClasses = new HashMap<>();
    private static final Map<String, Set<String>> classAliases = new HashMap<>();
    private static final Map<String, Set<String>> allClassNames = new HashMap<>();
    private static final Map<String, List<String[]>> groupClasses = new HashMap<>();
    private static final Map<String, List<String[]>> methodsByOwner = new HashMap<>();
    private static final Map<String, List<String[]>> fieldsByOwner = new HashMap<>();

    private static volatile int namespace;
    private static volatile ClassLoader gameLoader;

    static {
        load();
    }

    private RuntimeMappings() {
    }

    public static void configure(int runtimeNamespace, ClassLoader loader) {
        namespace = runtimeNamespace;
        if (loader != null) {
            gameLoader = loader;
        }
    }

    public static int namespace() {
        return namespace;
    }

    public static ClassLoader gameLoader() {
        return gameLoader;
    }

    public static String className(String name) {
        String internalName = name.replace('.', '/');
        String[] aliases = classes.get(internalName);
        if (aliases == null) {
            String named = namedClasses.get(internalName);
            return named == null ? internalName : runtimeClassName(classes.get(named));
        }
        return runtimeClassName(aliases);
    }

    /**
     * Every name a class can have at runtime, preferred one first. The
     * namespace is inferred from whichever hook class was transformed last, so
     * a single wrong guess must not make the whole reflection layer blind.
     */
    public static List<String> classNames(String name) {
        String internalName = name.replace('.', '/');
        String[] aliases = classes.get(internalName);
        if (aliases == null) {
            String named = namedClasses.get(internalName);
            aliases = named == null ? null : classes.get(named);
        }
        Set<String> names = new LinkedHashSet<>();
        if (aliases != null && namespace >= 0 && namespace + 1 < aliases.length) {
            names.add(aliases[namespace + 1]);
        }
        Set<String> everyName = allClassNames.get(internalName);
        if (everyName != null) {
            names.addAll(everyName);
        } else if (aliases != null) {
            names.addAll(Arrays.asList(aliases));
        } else {
            names.add(internalName);
        }
        return new ArrayList<>(names);
    }

    public static boolean matchesClass(Class<?> type, String namedInternalName) {
        if (type == null) {
            return false;
        }
        String actualName = type.getName().replace('.', '/');
        String expectedName = namedInternalName.replace('.', '/');
        Set<String> aliases = allClassNames.get(expectedName);
        if (aliases == null) {
            String named = namedClasses.get(expectedName);
            aliases = named == null ? null : allClassNames.get(named);
        }
        if (aliases == null) {
            return actualName.equals(expectedName);
        }
        return aliases.contains(actualName);
    }

    public static List<String> memberNames(String ownerName, String name, boolean field) {
        String internalOwner = ownerName.replace('.', '/');
        Set<String> owners = classAliases.getOrDefault(internalOwner,
                Set.of(namedClasses.getOrDefault(internalOwner, internalOwner)));
        Map<String, List<String[]>> mappings = field ? fieldsByOwner : methodsByOwner;
        List<String[]> ownerMappings = new ArrayList<>();
        Set<String> matchedOfficialNames = new LinkedHashSet<>();
        for (String owner : owners) {
            List<String[]> members = mappings.getOrDefault(owner, List.of());
            ownerMappings.addAll(members);
            for (String[] mapping : members) {
                if (containsName(mapping, name)) {
                    // The official name is unique per member and is present in
                    // both named rows; an intermediary name can be empty.
                    matchedOfficialNames.add(mapping[1]);
                }
            }
        }
        Set<String> names = new LinkedHashSet<>();
        for (String[] mapping : ownerMappings) {
            if (!matchedOfficialNames.contains(mapping[1])) {
                continue;
            }
            // Emit Yarn and Mojang names for the same member. The runtime uses
            // one of them; trying both makes modules namespace-independent.
            names.add(mapping[0]);
            names.add(mapping[1]);
            names.add(mapping[2]);
        }
        names.add(name);
        return new ArrayList<>(names);
    }

    private static boolean containsName(String[] mapping, String name) {
        return mapping[0].equals(name) || mapping[1].equals(name) || mapping[2].equals(name);
    }

    private static String runtimeClassName(String[] aliases) {
        if (aliases == null) {
            return "";
        }
        // Namespace 1 is intermediary; namespace 0 is the named/official row.
        // The alias at index 1 is the obfuscated name, which only exists in an
        // obfuscated runtime.
        return aliases[namespace == 1 ? 2 : 0];
    }

    private static void load() {
        InputStream resource = RuntimeMappings.class.getResourceAsStream("/bl/agent/runtime-mappings.tsv");
        if (resource == null) {
            throw new ExceptionInInitializerError("Missing generated Minecraft runtime mappings");
        }
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(resource, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                String[] parts = line.split("\t", -1);
                if (parts.length == 0) {
                    continue;
                }
                if (parts[0].equals("C") && parts.length == 4) {
                    String namedName = parts[1];
                    String[] aliases = { namedName, parts[2], parts[3] };
                    classes.put(namedName, aliases);
                    namedClasses.put(namedName, namedName);
                    namedClasses.put(parts[2], namedName);
                    namedClasses.put(parts[3], namedName);
                    classAliases.computeIfAbsent(parts[2], ignored -> new LinkedHashSet<>()).add(namedName);
                    classAliases.computeIfAbsent(parts[3], ignored -> new LinkedHashSet<>()).add(namedName);
                    groupClasses.computeIfAbsent(parts[2] + "\u0000" + parts[3],
                            ignored -> new ArrayList<>()).add(aliases);
                } else if ((parts[0].equals("M") || parts[0].equals("F")) && parts.length == 5) {
                    Map<String, List<String[]>> ownerMappings = parts[0].equals("F")
                            ? fieldsByOwner : methodsByOwner;
                    ownerMappings.computeIfAbsent(parts[1], ignored -> new ArrayList<>())
                            .add(new String[] { parts[3], parts[4], parts[2] });
                }
            }
        } catch (IOException error) {
            throw new ExceptionInInitializerError(error);
        }
        for (List<String[]> group : groupClasses.values()) {
            Set<String> all = new LinkedHashSet<>();
            Set<String> namedOwners = new LinkedHashSet<>();
            for (String[] aliases : group) {
                all.addAll(Arrays.asList(aliases));
                namedOwners.add(aliases[0]);
            }
            for (String[] aliases : group) {
                for (String alias : aliases) {
                    allClassNames.computeIfAbsent(alias, ignored -> new LinkedHashSet<>()).addAll(all);
                    classAliases.computeIfAbsent(alias, ignored -> new LinkedHashSet<>())
                            .addAll(namedOwners);
                }
            }
        }
    }
}
