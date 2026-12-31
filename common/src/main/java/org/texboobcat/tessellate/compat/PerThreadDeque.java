package org.texboobcat.tessellate.compat;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Iterator;
import java.util.NoSuchElementException;

// A stack of what is being worked on right now, as Collective keeps of the mobs that are dropping
// their loot: an item that appears belongs to the mob on top. With regions each thread has its own
// work, so each sees only its own stack. A lock would not do: the mob on top could be another
// region's, and the item would be counted as that mob's.
public final class PerThreadDeque<E> extends ArrayDeque<E> {

    // Not set yet while the constructor of ArrayDeque runs, which calls nothing below.
    private final transient ThreadLocal<ArrayDeque<E>> own = ThreadLocal.withInitial(ArrayDeque::new);

    @Override
    public void addFirst(E element) {
        own.get().addFirst(element);
    }

    @Override
    public void addLast(E element) {
        own.get().addLast(element);
    }

    @Override
    public boolean addAll(Collection<? extends E> elements) {
        return own.get().addAll(elements);
    }

    @Override
    public E pollFirst() {
        return own.get().pollFirst();
    }

    @Override
    public E pollLast() {
        return own.get().pollLast();
    }

    @Override
    public E peekFirst() {
        return own.get().peekFirst();
    }

    @Override
    public E peekLast() {
        return own.get().peekLast();
    }

    @Override
    public E getFirst() {
        return own.get().getFirst();
    }

    @Override
    public E getLast() {
        return own.get().getLast();
    }

    @Override
    public E removeFirst() {
        E first = pollFirst();
        if (first == null) {
            throw new NoSuchElementException();
        }
        return first;
    }

    @Override
    public E removeLast() {
        E last = pollLast();
        if (last == null) {
            throw new NoSuchElementException();
        }
        return last;
    }

    @Override
    public boolean removeFirstOccurrence(Object element) {
        return own.get().removeFirstOccurrence(element);
    }

    @Override
    public boolean removeLastOccurrence(Object element) {
        return own.get().removeLastOccurrence(element);
    }

    @Override
    public boolean contains(Object element) {
        return own.get().contains(element);
    }

    @Override
    public boolean isEmpty() {
        return own.get().isEmpty();
    }

    @Override
    public int size() {
        return own.get().size();
    }

    @Override
    public Iterator<E> iterator() {
        return own.get().iterator();
    }

    @Override
    public Iterator<E> descendingIterator() {
        return own.get().descendingIterator();
    }

    @Override
    public void clear() {
        own.get().clear();
    }
}
