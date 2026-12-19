# Gateway (nginx) con la web de usuarios, el dashboard y la app de mantenimiento.
FROM nginx:1.27.3-alpine
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY public/ /usr/share/nginx/html/
EXPOSE 80
