FROM python:3.12-alpine

WORKDIR /app
ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1

COPY server.py index.html /app/
RUN sed -i 's/\r$//' /app/server.py

EXPOSE 9090
USER nobody

CMD ["python", "/app/server.py"]
