"""Prints the SHA-256 of everything frozen for questions-holdout-v3; run from the repository root."""
import hashlib
FILES = '''ai-agent-eval/src/test/resources/knowledge/questions-holdout-v3.json
ai-agent-eval/src/test/resources/knowledge/hotels-holdout-v3.json
ai-agent-eval/src/test/resources/knowledge/GATES-holdout-v3.md
ai-agent-eval/src/test/java/com/example/aiagent/orchestration/KnowledgeLiveEvaluationEntryTest.java
ai-agent-service/src/main/java/com/example/aiagent/knowledge/PassageAnswer.java
ai-agent-service/src/main/java/com/example/aiagent/orchestration/AgentOrchestrator.java
ai-agent-service/src/main/java/com/example/aiagent/orchestration/KnowledgeAnswers.java
ai-agent-service/src/main/java/com/example/aiagent/orchestration/SelectedTarget.java
hotel-service/src/main/resources/help/help-articles-v1.json
hotel-service/src/main/java/com/example/hotelservice/search/PassageRanker.java
hotel-service/src/main/java/com/example/hotelservice/search/HelpArticles.java
hotel-service/src/test/java/com/example/hotelservice/search/PassageRetrievalEvaluationTest.java'''.split()
for f in FILES:
    print(hashlib.sha256(open(f, 'rb').read().replace(b'\r\n', b'\n')).hexdigest() + '  ' + f)
