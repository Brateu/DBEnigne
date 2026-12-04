package db.util;

import java.util.NoSuchElementException;
import java.util.Objects;

/**
 * Doubly linked list that hands out its nodes.
 *
 * <p>A caller that keeps a node can remove that element in constant time, which {@link
 * java.util.LinkedList} does not allow.
 *
 * @param <T> element type
 */
public class DoublyLinkedList<T> {
    /**
     * Node of the list, holding one element.
     *
     * @param <T> element type
     */
    public static class Node<T> {
        private final T data;
        Node<T> next;
        Node<T> prev;

        /** Creates a node that is not linked into a list. */
        Node(T data) {
            this.data = data;
        }

        /**
         * Returns the element stored in this node.
         *
         * @return the element
         */
        public T getData() {
            return this.data;
        }
    }

    private Node<T> head;
    private Node<T> tail;
    private int size;

    /** Creates an empty list. */
    public DoublyLinkedList() {
    }

    /**
     * Returns whether the list has no elements.
     *
     * @return {@code true} if the list is empty
     */
    public boolean isEmpty() {
        return head == null;
    }

    /**
     * Returns the number of elements in the list.
     *
     * @return the size
     */
    public int size() {
        return size;
    }

    /**
     * Adds an element at the front of the list.
     *
     * @param data element to add
     * @return the node holding the element
     */
    public Node<T> addFirst(T data) {
        Node<T> newNode = new Node<>(data);
        newNode.next = head;
        newNode.prev = null;

        if (head != null) {
            head.prev = newNode;
        }
        head = newNode;

        if (tail == null) {
            tail = newNode;
        }
        size++;
        return newNode;
    }

    /**
     * Adds an element at the back of the list.
     *
     * @param data element to add
     * @return the node holding the element
     */
    public Node<T> addLast(T data) {
        Node<T> newNode = new Node<>(data);
        newNode.next = null;
        newNode.prev = tail;

        if (tail != null) {
            tail.next = newNode;
        }
        tail = newNode;

        if (head == null) {
            head = newNode;
        }
        size++;
        return newNode;
    }

    /**
     * Removes the first element of the list.
     *
     * @return the removed element
     * @throws NoSuchElementException if the list is empty
     */
    public T removeFirst() {
        if (head == null) {
            throw new NoSuchElementException("list is empty");
        }
        Node<T> node = head;
        remove(head);
        return node.data;
    }

    /**
     * Removes a node from the list in constant time.
     *
     * @param node node previously returned by this list
     * @throws NullPointerException if {@code node} is null
     * @throws IllegalArgumentException if the node is not in the list
     */
    public void remove(Node<T> node) {
        Objects.requireNonNull(node, "node must not be null");
        if (node.prev == null && node != head) {
            throw new IllegalArgumentException("node is not in the list");
        }

        if (node.prev != null) {
            node.prev.next = node.next;
        } else {
            head = node.next;
        }
        if (node.next != null) {
            node.next.prev = node.prev;
        } else {
            tail = node.prev;
        }
        node.next = node.prev = null;
        size--;
    }

    /**
     * Returns the first node without removing it.
     *
     * @return the first node
     * @throws NoSuchElementException if the list is empty
     */
    public Node<T> peekFirst() {
        if (head == null) {
            throw new NoSuchElementException("list is empty");
        }
        return head;
    }

    /**
     * Returns the last node without removing it.
     *
     * @return the last node
     * @throws NoSuchElementException if the list is empty
     */
    public Node<T> peekLast() {
        if (tail == null) {
            throw new NoSuchElementException("list is empty");
        }
        return tail;
    }
}
