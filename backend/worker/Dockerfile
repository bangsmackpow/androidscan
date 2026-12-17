FROM ubuntu:24.04

ENV DEBIAN_FRONTEND=noninteractive \
    PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1 \
    OPENMVS_VERSION=v2.4.0

RUN apt-get update && apt-get install -y --no-install-recommends \
        ca-certificates \
        curl \
        unzip \
        python3 \
        python3-venv \
        colmap \
        libgl1 \
        libglib2.0-0 \
        libgomp1 \
    && rm -rf /var/lib/apt/lists/*

# Pre-built OpenMVS binaries (CPU, statically bundled dependencies).
RUN curl -fsSL "https://github.com/cdcseacave/openMVS/releases/download/${OPENMVS_VERSION}/OpenMVS_Ubuntu_x64.zip" \
        -o /tmp/openmvs.zip \
    && unzip -j /tmp/openmvs.zip \
        InterfaceCOLMAP DensifyPointCloud ReconstructMesh TextureMesh \
        -d /usr/local/bin \
    && chmod +x \
        /usr/local/bin/InterfaceCOLMAP \
        /usr/local/bin/DensifyPointCloud \
        /usr/local/bin/ReconstructMesh \
        /usr/local/bin/TextureMesh \
    && rm /tmp/openmvs.zip

RUN python3 -m venv /opt/venv
ENV PATH="/opt/venv/bin:$PATH"

WORKDIR /app
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt

COPY pipeline.py worker.py ./

CMD ["python", "worker.py"]
