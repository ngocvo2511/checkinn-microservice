"""Prints the SHA-256 of everything frozen for questions-holdout-v1; run from the repository root."""
import hashlib
FILES = '''ai-agent-eval/src/test/resources/knowledge/questions-holdout-v1.json
ai-agent-eval/src/test/resources/knowledge/hotels-holdout-v1.json
ai-agent-eval/src/test/resources/knowledge/GATES-holdout-v1.md
ai-agent-eval/src/test/java/com/example/aiagent/orchestration/KnowledgeLiveEvaluationEntryTest.java
ai-agent-service/src/main/java/com/example/aiagent/knowledge/PassageAnswer.java
ai-agent-service/src/main/java/com/example/aiagent/orchestration/KnowledgeAnswers.java
hotel-service/src/main/resources/help/help-articles-v1.json
hotel-service/src/main/java/com/example/hotelservice/search/PassageRanker.java
hotel-service/src/main/java/com/example/hotelservice/search/HelpArticles.java
hotel-service/src/test/java/com/example/hotelservice/search/PassageRetrievalEvaluationTest.java'''.split()
for f in FILES:
    print(hashlib.sha256(open(f, 'rb').read().replace(b'\r\n', b'\n')).hexdigest() + '  ' + f)
