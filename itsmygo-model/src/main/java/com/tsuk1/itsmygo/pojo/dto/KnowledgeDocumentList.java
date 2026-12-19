package com.tsuk1.itsmygo.pojo.dto;

import com.tsuk1.itsmygo.pojo.vo.KnowledgeDocumentView;

import java.util.List;

public record KnowledgeDocumentList(long total, List<KnowledgeDocumentView> documents) {
}
