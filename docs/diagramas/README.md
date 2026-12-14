# Diagramas de arquitectura

Los diagramas del informe final (sección 4.2 del enunciado), con su fuente para poder regenerarlos. Siguen el modelo C4, de fuera hacia dentro:

1. **Contexto:** quién usa UrbanMove y de qué sistemas externos depende.
2. **Contenedores:** qué aplicaciones y almacenes de datos lo forman. Un contenedor de C4 no es un contenedor Docker: una Lambda o un bucket también lo son.
3. **Componentes:** qué hay dentro de Reservations y de Rides.
4. **Código:** no se dibuja; es el propio repositorio.

Las secuencias son los diagramas dinámicos de C4: muestran el orden de las llamadas en un flujo concreto.

| Diagrama | Qué muestra | Fuente | Imagen |
| :--- | :--- | :--- | :--- |
| Vista de contexto (nivel 1) | Actores, aplicaciones cliente, sistemas externos simulados y límite del sistema | [contexto.mmd](contexto.mmd) | [contexto.png](contexto.png) |
| Vista de contenedores (nivel 2) | Aplicaciones, servicios, Lambdas, bus de eventos, Data Lake y bases de datos | [contenedores.dot](contenedores.dot) | [contenedores-mejorado.png](contenedores-mejorado.png) |
| Componentes de Reservations (nivel 3) | Clases del servicio y qué llama a qué | [componentes-reservations.mmd](componentes-reservations.mmd) | [componentes-reservations.png](componentes-reservations.png) |
| Componentes de Rides (nivel 3) | Idem, con sus tres clientes (Availability, Reservations, Zones) | [componentes-rides.mmd](componentes-rides.mmd) | [componentes-rides.png](componentes-rides.png) |
| Secuencia: reserva | Reserva con y sin conflicto, y con Availability caída | [secuencia-reserva.mmd](secuencia-reserva.mmd) | [secuencia-reserva.png](secuencia-reserva.png) |
| Secuencia: viaje | Inicio con reserva y fin del viaje | [secuencia-inicio-viaje.mmd](secuencia-inicio-viaje.mmd) | [secuencia-inicio-viaje.png](secuencia-inicio-viaje.png) |
| Secuencia: mantenimiento | De la batería baja a la vuelta al servicio | [secuencia-mantenimiento.mmd](secuencia-mantenimiento.mmd) | [secuencia-mantenimiento.png](secuencia-mantenimiento.png) |
| Secuencia: recolocación | De la demanda a la orden completada | [secuencia-recolocacion.mmd](secuencia-recolocacion.mmd) | [secuencia-recolocacion.png](secuencia-recolocacion.png) |

## Cómo regenerarlos

Los `.mmd` son Mermaid y el `.dot`, Graphviz. Con `npm i -g @mermaid-js/mermaid-cli` y Graphviz instalados:

```
mmdc -i contexto.mmd -o contexto.png -s 2 -b white
dot -Tpng -Gdpi=130 contenedores.dot -o contenedores-mejorado.png
```

Los nombres de clases, endpoints y estados salen del código (`services/reservations`, `services/rides`) y de [states.md](../states.md); si cambian, hay que actualizar el diagrama.
