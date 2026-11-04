package com.natsu.lightbox.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

class TreeBuilderTest {

    private record Node(long id, Long parentId, int sortOrder, List<Node> children) {
        Node(long id, Long parentId, int sortOrder) {
            this(id, parentId, sortOrder, new ArrayList<>());
        }
    }

    private static final Function<Node, Long> ID = Node::id;
    private static final Function<Node, Long> PARENT = Node::parentId;
    private static final Function<Node, List<Node>> CHILDREN = Node::children;
    private static final Comparator<Node> ORDER =
            Comparator.comparingInt(Node::sortOrder).thenComparingLong(Node::id);

    @Test
    void emptyInputReturnsEmptyRoots() {
        assertThat(TreeBuilder.build(List.of(), ID, PARENT, CHILDREN, ORDER)).isEmpty();
    }

    @Test
    void singleRoot() {
        Node root = new Node(1L, null, 0);
        List<Node> roots = TreeBuilder.build(List.of(root), ID, PARENT, CHILDREN, ORDER);
        assertThat(roots).containsExactly(root);
        assertThat(root.children()).isEmpty();
    }

    @Test
    void parentChildLinking() {
        Node parent = new Node(1L, null, 0);
        Node child = new Node(2L, 1L, 0);
        List<Node> roots = TreeBuilder.build(List.of(parent, child), ID, PARENT, CHILDREN, ORDER);
        assertThat(roots).containsExactly(parent);
        assertThat(parent.children()).containsExactly(child);
    }

    @Test
    void missingParentBecomesRoot() {
        Node orphan = new Node(2L, 99L, 0);
        Node root = new Node(1L, null, 1);
        List<Node> roots = TreeBuilder.build(List.of(orphan, root), ID, PARENT, CHILDREN, ORDER);
        assertThat(roots).extracting(Node::id).containsExactly(2L, 1L);
    }

    @Test
    void recursiveSortBySortOrderThenId() {
        Node root = new Node(1L, null, 0);
        Node c2 = new Node(3L, 1L, 2);
        Node c1 = new Node(2L, 1L, 1);
        Node c1b = new Node(5L, 1L, 1);
        Node g = new Node(4L, 2L, 0);
        List<Node> roots = TreeBuilder.build(List.of(root, c2, c1, c1b, g), ID, PARENT, CHILDREN, ORDER);
        assertThat(roots).containsExactly(root);
        assertThat(root.children()).extracting(Node::id).containsExactly(2L, 5L, 3L);
        assertThat(c1.children()).containsExactly(g);
    }
}
