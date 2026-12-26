package com.exam.util;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 前缀树（Trie）检索：用于题库题干与知识点的前缀联想搜索。
 * 对中文按字符粒度建树，支持任意前缀 O(len(prefix)) 命中候选集合，
 * 相比全表 LIKE '%关键词%' 在频繁检索场景下更省数据库 I/O。
 */
public final class Trie {
    private final Node root = new Node();

    private static final class Node {
        final Map<Character, Node> children = new HashMap<>();
        final Set<Integer> ids = new HashSet<>();
    }

    public void insert(String text, int id) {
        if (text == null) return;
        String s = text.trim().toLowerCase();
        Node cur = root;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c)) continue;
            cur = cur.children.computeIfAbsent(c, k -> new Node());
            if (i < 24) cur.ids.add(id);
        }
        cur.ids.add(id);
    }

    public List<Integer> prefixSearch(String prefix) {
        if (prefix == null || prefix.trim().isEmpty()) return new ArrayList<>();
        Node cur = root;
        String s = prefix.trim().toLowerCase();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c)) continue;
            cur = cur.children.get(c);
            if (cur == null) return Collections.emptyList();
        }
        List<Integer> result = new ArrayList<>(cur.ids);
        Collections.sort(result);
        return result;
    }

    public int nodeCount() {
        return count(root);
    }

    private int count(Node n) {
        int total = 1;
        for (Node c : n.children.values()) total += count(c);
        return total;
    }
}
