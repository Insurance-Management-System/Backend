FROM python:3.12-slim
WORKDIR /app
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt
COPY . .
# Persistent Chroma vector store - mounted as a named volume in docker-compose so the index
# survives container restarts and doesn't need a full re-embed every time.
RUN mkdir -p /data/chroma
EXPOSE 8086
CMD ["python", "app.py"]
