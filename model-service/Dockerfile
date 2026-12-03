FROM python:3.12-slim

# curl is for the health check
RUN apt-get update && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /app

# CPU build of PyTorch by default. For an NVIDIA GPU, set TORCH_INDEX_URL to the matching CUDA build
# (see pytorch.org) and give the container the GPU in docker-compose.yml.
ARG TORCH_INDEX_URL=https://download.pytorch.org/whl/cpu
RUN pip install --no-cache-dir torch --index-url ${TORCH_INDEX_URL}
COPY model-service/requirements.txt .
COPY receipt-runner/requirements.txt ./receipt-runner-requirements.txt
RUN pip install --no-cache-dir -r requirements.txt -r receipt-runner-requirements.txt

COPY model-service/app.py model-service/models.py model-service/parsing.py model-service/receipt_worker.py receipt-runner/receipt_service.py ./

# Model weights download on first start into this folder; mount a volume so restarts are fast
ENV HF_HOME=/models
EXPOSE 8000
HEALTHCHECK --interval=10s --timeout=5s --start-period=600s --retries=10 \
    CMD curl -fsS http://localhost:8000/health || exit 1
CMD ["uvicorn", "app:app", "--host", "0.0.0.0", "--port", "8000"]
