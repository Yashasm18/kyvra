package io.kyvra.core.eviction;

import java.util.HashMap;
import java.util.Map;

/**
 * Exact Least-Recently-Used tracking in O(1) per operation.
 *
 * <p>Implemented from scratch (deliberately not {@code LinkedHashMap}) with
 * the classic pairing of a hash map and an intrusive doubly linked list:</p>
 *
 * <pre>
 *   head (sentinel) &lt;-&gt; MRU &lt;-&gt; ... &lt;-&gt; LRU &lt;-&gt; tail (sentinel)
 * </pre>
 *
 * <ul>
 *   <li>{@code onTouch}: unlink the node and splice it behind the head.</li>
 *   <li>{@code selectVictim}: the node in front of the tail.</li>
 *   <li>Sentinel head/tail nodes remove every null check on unlink.</li>
 * </ul>
 */
public final class LruEvictionPolicy implements EvictionPolicy {

    private static final class Node {
        final String key;
        Node prev, next;
        Node(String key) { this.key = key; }
    }

    private final Map<String, Node> index = new HashMap<>();
    private final Node head = new Node(null); // most recently used side
    private final Node tail = new Node(null); // least recently used side

    public LruEvictionPolicy() {
        head.next = tail;
        tail.prev = head;
    }

    @Override
    public void onTouch(String key) {
        Node node = index.get(key);
        if (node == null) {
            node = new Node(key);
            index.put(key, node);
        } else {
            unlink(node);
        }
        linkAfterHead(node);
    }

    @Override
    public void onRemove(String key) {
        Node node = index.remove(key);
        if (node != null) unlink(node);
    }

    @Override
    public String selectVictim() {
        Node lru = tail.prev;
        return (lru == head) ? null : lru.key;
    }

    @Override
    public void clear() {
        index.clear();
        head.next = tail;
        tail.prev = head;
    }

    /** Number of tracked keys — exposed for tests. */
    public int size() {
        return index.size();
    }

    private void unlink(Node node) {
        node.prev.next = node.next;
        node.next.prev = node.prev;
    }

    private void linkAfterHead(Node node) {
        node.next = head.next;
        node.prev = head;
        head.next.prev = node;
        head.next = node;
    }
}
