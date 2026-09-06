package com.natsu.lightbox.common;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import lombok.extern.slf4j.Slf4j;

/**
 * Builds a forest from a flat node list using parent ids, then recursively sorts each level.
 * Nodes whose parent is null or missing become roots (orphan → root).
 * Nodes trapped in a parent cycle cannot appear in any level and are dropped with a warning.
 */
@Slf4j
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

        warnIfNodesDropped(nodeMap, roots, idFn, childrenFn);
        sortTree(roots, childrenFn, order);
        return roots;
    }

    /**
     * Writes are guarded against cycles (self-parent, walking the parent chain),
     * so dropped nodes should never happen; the warning is a tripwire for data drift.
     */
    private static <N, ID> void warnIfNodesDropped(Map<ID, N> nodeMap,
                                                   List<N> roots,
                                                   Function<N, ID> idFn,
                                                   Function<N, List<N>> childrenFn) {
        if (roots.size() == nodeMap.size()) {
            return;
        }
        Set<ID> reachable = new HashSet<>();
        Deque<N> pending = new ArrayDeque<>(roots);
        while (!pending.isEmpty()) {
            N node = pending.poll();
            if (!reachable.add(idFn.apply(node))) {
                continue;
            }
            for (N child : childrenFn.apply(node)) {
                pending.push(child);
            }
        }
        if (reachable.size() != nodeMap.size()) {
            log.warn("TreeBuilder dropped {} node(s) not reachable from any root (parent cycle likely)",
                nodeMap.size() - reachable.size());
        }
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
