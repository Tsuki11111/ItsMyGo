package com.tsuk1.itsmygo.dto;

import com.tsuk1.itsmygo.vo.KnowledgeDocumentView;

import java.util.List;

public record KnowledgeDocumentList(long total, List<KnowledgeDocumentView> documents) {
}
