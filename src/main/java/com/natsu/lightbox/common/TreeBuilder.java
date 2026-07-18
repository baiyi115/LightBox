package com.natsu.lightbox.common;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Builds a forest from a flat node list using parent ids, then recursively sorts each level.
 * Nodes whose parent is null or missing become roots (orphan → root).
 */
public final class TreeBuilder {

    private TreeBuilder() {
    }

    public static <N, ID> List<N> build(
            Iterable<N> nodesInOrder,
            Function<N, ID> idFn,
            Function<N, ID> parentIdFn,
            Function<N, List<N>> childrenFn,
            Comparator<N> order) {
        Map<ID, N> nodeMap = new LinkedHashMap<>();
        for (N node : nodesInOrder) {
            nodeMap.put(idFn.apply(node), node);
        }

        List<N> roots = new ArrayList<>();
        for (N node : nodeMap.values()) {
            ID parentId = parentIdFn.apply(node);
            N parent = parentId == null ? null : nodeMap.get(parentId);
            if (parent == null) {
                roots.add(node);
            } else {
                childrenFn.apply(parent).add(node);
            }
        }

        sortTree(roots, childrenFn, order);
        return roots;
    }

    private static <N> void sortTree(
            List<N> nodes,
            Function<N, List<N>> childrenFn,
            Comparator<N> order) {
        nodes.sort(order);
        for (N node : nodes) {
            sortTree(childrenFn.apply(node), childrenFn, order);
        }
    }
}
