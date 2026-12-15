package com.tsuk1.itsmygo.pojo.dto.knowledge;

import com.tsuk1.itsmygo.pojo.vo.knowledge.KnowledgeDocumentView;

import java.util.List;

public record KnowledgeDocumentList(long total, List<KnowledgeDocumentView> documents) {
}
