package com.s3g.midixy;

import java.util.Set;

final class ProjectFilename {
    static final int MAX_STEM = 64;
    private static final String EXTENSION = RoutSceneLibrary.PROJECT_EXTENSION;

    private ProjectFilename() {}

    static String stem(String entered) {
        String name = entered.trim();
        if (RoutWebShare.isProject(name)) name = name.substring(0, name.length() - EXTENSION.length()).trim();
        return name;
    }

    static String error(String entered) {
        String name = stem(entered);
        if (name.isEmpty()) return "Enter a project name";
        if (name.length() > MAX_STEM) return "Use up to " + MAX_STEM + " characters";
        if (!RoutWebShare.validName(name + EXTENSION) || name.endsWith(".")) {
            return "Use a filename without leading or trailing dots, slashes or reserved characters";
        }
        return null;
    }

    static String available(String stem, Set<String> existing) {
        String name = stem + EXTENSION;
        for (int copy = 2; existing.contains(name); copy++) {
            String suffix = " (" + copy + ")";
            int end = Math.min(stem.length(), MAX_STEM - suffix.length());
            if (end > 0 && Character.isHighSurrogate(stem.charAt(end - 1))) end--;
            name = stem.substring(0, end) + suffix + EXTENSION;
        }
        return name;
    }
}
