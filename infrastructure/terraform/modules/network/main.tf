# VPC with public subnets (ALB, NAT) and private subnets (tasks, data stores) across AZs.
variable "name" { type = string }
variable "cidr" { type = string }
variable "az_count" {
  type    = number
  default = 2
}
variable "single_nat_gateway" {
  description = "Cheaper single NAT for non-production"
  type        = bool
  default     = true
}

data "aws_availability_zones" "available" { state = "available" }

locals {
  azs = slice(data.aws_availability_zones.available.names, 0, var.az_count)
}

resource "aws_vpc" "this" {
  cidr_block           = var.cidr
  enable_dns_hostnames = true
  enable_dns_support   = true
  tags                 = { Name = var.name }
}

resource "aws_internet_gateway" "this" {
  vpc_id = aws_vpc.this.id
  tags   = { Name = var.name }
}

resource "aws_subnet" "public" {
  count                   = var.az_count
  vpc_id                  = aws_vpc.this.id
  cidr_block              = cidrsubnet(var.cidr, 4, count.index)
  availability_zone       = local.azs[count.index]
  map_public_ip_on_launch = false
  tags                    = { Name = "${var.name}-public-${count.index}" }
}

resource "aws_subnet" "private" {
  count             = var.az_count
  vpc_id            = aws_vpc.this.id
  cidr_block        = cidrsubnet(var.cidr, 4, count.index + 8)
  availability_zone = local.azs[count.index]
  tags              = { Name = "${var.name}-private-${count.index}" }
}

resource "aws_eip" "nat" {
  count  = var.single_nat_gateway ? 1 : var.az_count
  domain = "vpc"
}

resource "aws_nat_gateway" "this" {
  count         = var.single_nat_gateway ? 1 : var.az_count
  allocation_id = aws_eip.nat[count.index].id
  subnet_id     = aws_subnet.public[count.index].id
  tags          = { Name = "${var.name}-nat-${count.index}" }
}

resource "aws_route_table" "public" {
  vpc_id = aws_vpc.this.id
  route {
    cidr_block = "0.0.0.0/0"
    gateway_id = aws_internet_gateway.this.id
  }
}

resource "aws_route_table_association" "public" {
  count          = var.az_count
  subnet_id      = aws_subnet.public[count.index].id
  route_table_id = aws_route_table.public.id
}

resource "aws_route_table" "private" {
  count  = var.az_count
  vpc_id = aws_vpc.this.id
  route {
    cidr_block     = "0.0.0.0/0"
    nat_gateway_id = aws_nat_gateway.this[var.single_nat_gateway ? 0 : count.index].id
  }
}

resource "aws_route_table_association" "private" {
  count          = var.az_count
  subnet_id      = aws_subnet.private[count.index].id
  route_table_id = aws_route_table.private[count.index].id
}

output "vpc_id" { value = aws_vpc.this.id }
output "vpc_cidr" { value = aws_vpc.this.cidr_block }
output "public_subnet_ids" { value = aws_subnet.public[*].id }
output "private_subnet_ids" { value = aws_subnet.private[*].id }

# Dedicated IPv4 execution subnets. The ACL denies ordinary private-network routes
# except the explicit datastore ports. AWS reserved services (including task metadata
# and the VPC DNS resolver) are not reliably filtered by NACLs; application guards remain mandatory.
resource "aws_subnet" "execution" {
  count             = var.az_count
  vpc_id            = aws_vpc.this.id
  cidr_block        = cidrsubnet(var.cidr, 4, count.index + 12)
  availability_zone = local.azs[count.index]
  tags              = { Name = "${var.name}-execution-${count.index}" }
}

resource "aws_route_table_association" "execution" {
  count          = var.az_count
  subnet_id      = aws_subnet.execution[count.index].id
  route_table_id = aws_route_table.private[count.index].id
}

resource "aws_network_acl" "execution" {
  vpc_id     = aws_vpc.this.id
  subnet_ids = aws_subnet.execution[*].id
  tags       = { Name = "${var.name}-execution" }
}

locals {
  data_ports = [5432, 6379, 5671]
  execution_data_rules = flatten([
    for i in range(var.az_count) : [
      for j, port in local.data_ports : {
        number = 10 + i * length(local.data_ports) + j
        cidr   = aws_subnet.private[i].cidr_block
        port   = port
      }
    ]
  ])
  execution_denied_cidrs = [var.cidr, "0.0.0.0/8", "10.0.0.0/8", "100.64.0.0/10", "127.0.0.0/8", "169.254.0.0/16", "172.16.0.0/12", "192.168.0.0/16", "198.18.0.0/15", "224.0.0.0/3"]
}

resource "aws_network_acl_rule" "execution_data" {
  for_each       = { for r in local.execution_data_rules : tostring(r.number) => r }
  network_acl_id = aws_network_acl.execution.id
  rule_number    = each.value.number
  egress         = true
  protocol       = "tcp"
  rule_action    = "allow"
  cidr_block     = each.value.cidr
  from_port      = each.value.port
  to_port        = each.value.port
}

resource "aws_network_acl_rule" "execution_deny" {
  for_each       = { for i, cidr in local.execution_denied_cidrs : tostring(i) => cidr }
  network_acl_id = aws_network_acl.execution.id
  rule_number    = 100 + tonumber(each.key)
  egress         = true
  protocol       = "-1"
  rule_action    = "deny"
  cidr_block     = each.value
}

resource "aws_network_acl_rule" "execution_public" {
  network_acl_id = aws_network_acl.execution.id
  rule_number    = 200
  egress         = true
  protocol       = "tcp"
  rule_action    = "allow"
  cidr_block     = "0.0.0.0/0"
  from_port      = 1
  to_port        = 65535
}

# NACLs are stateless; the task security group still rejects unsolicited inbound traffic.
resource "aws_network_acl_rule" "execution_return" {
  network_acl_id = aws_network_acl.execution.id
  rule_number    = 100
  egress         = false
  protocol       = "tcp"
  rule_action    = "allow"
  cidr_block     = "0.0.0.0/0"
  from_port      = 1024
  to_port        = 65535
}

output "execution_subnet_ids" { value = aws_subnet.execution[*].id }
