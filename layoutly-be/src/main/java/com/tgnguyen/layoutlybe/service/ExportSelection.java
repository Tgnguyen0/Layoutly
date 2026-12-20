package com.tgnguyen.layoutlybe.service;

import com.tgnguyen.layoutlybe.model.ir.DesignNode;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Chon root de export theo cac frame nguoi dung tick trong Layers.
 * Khong chon frame nao (null/rong) => hanh vi cu: DesignRootSelector.defaultPage(root) = tai tat ca.
 */
public final class ExportSelection {
    private ExportSelection() {}

    public static DesignNode resolve(DesignNode root, List<String> frameIds) {
        Set<String> wanted = new LinkedHashSet<>();
        if (frameIds != null) {
            for (String id : frameIds) {
                if (id != null && !id.isBlank()) wanted.add(id.trim().replace('-', ':'));
            }
        }
        if (wanted.isEmpty()) return DesignRootSelector.defaultPage(root);

        List<DesignNode> frames = new ArrayList<>();
        List<DesignNode> canvases = new ArrayList<>();
        collect(root, wanted, frames, canvases);
        if (frames.isEmpty() && canvases.isEmpty()) {
            throw new IllegalArgumentException("Khong tim thay frame da chon trong thiet ke.");
        }

        // DOCUMENT -> CANVAS -> frames da chon: moi frame thanh 1 trang (HTML AUTO, React, RN deu tach theo frame).
        List<DesignNode> documentChildren = new ArrayList<>();
        if (!frames.isEmpty()) {
            documentChildren.add(DesignNode.builder()
                    .id("layoutly-selection-canvas").name("Selection").type("CANVAS").children(frames).build());
        }
        documentChildren.addAll(canvases);
        return DesignNode.builder()
                .id("layoutly-selection").name("Selection").type("DOCUMENT").children(documentChildren).build();
    }

    /** Duyet theo thu tu cay; node khop thi lay nguyen node, khong di sau vao ben trong. */
    private static void collect(DesignNode node, Set<String> wanted, List<DesignNode> frames, List<DesignNode> canvases) {
        if (node == null) return;
        if (node.getId() != null && wanted.contains(node.getId())
                && !"DOCUMENT".equals(node.getType())) {
            if ("CANVAS".equals(node.getType())) canvases.add(node);
            else frames.add(node);
            return;
        }
        if (node.getChildren() != null) {
            for (DesignNode child : node.getChildren()) collect(child, wanted, frames, canvases);
        }
    }
}
